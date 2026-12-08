using System;
using System.Collections.Generic;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Threading.Tasks;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using PenRelay.Core;
using PenRelay.Host;

namespace PenRelay.Desktop;

public sealed partial class HostWindow
{
  private void ShowStartError(string message)
  {
    Model.ShowPhase(HostPhase.Failed, "연결 실패");
    ConnectionIssue.Message = message;
    ConnectionIssue.IsOpen = true;
    ConnectionIssue.StartBringIntoView();
  }
  private sealed record HostStartSettings(HostAddress? Address, PenMonitor Monitor, ushort SessionPort, ushort PairingPort);

  private void StartHost(object sender, RoutedEventArgs e)
  {
    if (session != null)
    {
      return;
    }

    var settings = ReadStartSettings();
    if (settings == null) return;
    var (address, monitor, sessionPort, pairingPort) = settings;
    DeviceTrust registered;
    try { registered = RegisteredDevices; }
    catch (Exception ex)
    {
      ShowStartError("등록된 기기 목록을 열 수 없습니다. " + ex.Message);
      return;
    }
    ConnectionIssue.IsOpen = false;
    preferences.SessionPort = sessionPort;
    preferences.PairingPort = pairingPort;
    Save();
    Issue.IsOpen = false;
    var route = SelectedRoute;
    var adbPath = preferences.AdbPath;
    HostSession? owner = null;
    void Post(Action change) => DispatcherQueue.TryEnqueue(() =>
    {
      if (session == owner)
      {
        change();
      }
    });
    var monitorKey = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(monitor.Identity)));
    var mapping = new PenMappingOptions(monitorKey, preferences.KeepAspect, preferences.QuarterTurns, Calibrate.IsChecked == true, monitor.Name);
    owner = new(mode => Post(() => ShowActiveMode(mode)),
        (pin, name) => Post(() => ShowConnectedPeer(pin, name)), mapping, pin =>
    {
      var folder = LibraryFolder(pin);
      var library = new PageLibrary(folder, update => Post(() => ShowSyncedLibrary(update)));
      Post(() => navigationSession = library);
      return library;
    }, sessionPort, pairingPort, registered);
    session = owner;
    UpdateCanvasVisibility();
    Model.ShowPhase(HostPhase.Waiting, $"연결 대기 중 · {Route.SelectedItem}");
    Workspace.Bind(owner.Replica);
    overlay?.Viewer.Bind(owner.Replica);
    SessionPortInput.IsEnabled = PairingPortInput.IsEnabled = Start.IsEnabled = Route.IsEnabled = Target.IsEnabled = Address.IsEnabled = Refresh.IsEnabled = false;
    Stop.IsEnabled = true;
    Rotation.IsEnabled = Aspect.IsEnabled = Calibrate.IsEnabled = false;
    running = RunHost(owner, route, address, monitor, adbPath, Post);
  }

  private async Task RunHost(HostSession owner, ConnectionRoute route, HostAddress? address,
      PenMonitor monitor, string? adbPath, Action<Action> post)
  {
    try
    {
      if (route == ConnectionRoute.Direct)
      {
        using var direct = new WifiDirectHost();
        var code = direct.ConfigureCode();
        DirectCode.Text = "수동 입력 코드 · " + code;
        SetQr(DirectQr, "PENRELAY-DIRECT-1:" + code);
        DirectJoinPanel.Visibility = Visibility.Visible;
        await direct.Run(owner.Token, ConfirmPeer, Report, async (ip, token) =>
        {
          listeningAddress = ip.ToString();
          try
          {
            await Task.Run(() => owner.Serve(ip, monitor, message => post(() => Report(message)), token));
          }
          finally
          {
            listeningAddress = null;
            ClearInvitation();
            Invite.IsEnabled = false;
            hostFingerprint = null;
            Ready.Text = "";
          }
        });
      }
      else
      {
        listeningAddress = address!.Ip;
        await Task.Run(() => owner.Run(route, IPAddress.Parse(address.Ip), monitor, adbPath,
                message => post(() => Report(message))));
      }
    }
    catch (OperationCanceledException) when (owner.Token.IsCancellationRequested) { }
    catch (Exception ex)
    {
      ShowStartError(ex.Message);
      Error(ex.Message);
    }
    finally
    {
      DirectCode.Text = "";
      SetQr(DirectQr, null);
      DirectJoinPanel.Visibility = Visibility.Collapsed;
      listeningAddress = null;
      session = null;
      Model.Diagnostic = owner.Telemetry.Summary();
      overlay?.Viewer.Bind(null);
      SessionPortInput.IsEnabled = PairingPortInput.IsEnabled = Start.IsEnabled = Route.IsEnabled = Target.IsEnabled = Address.IsEnabled = Refresh.IsEnabled = true;
      Stop.IsEnabled = Invite.IsEnabled = false;
      Rotation.IsEnabled = Aspect.IsEnabled = Calibrate.IsEnabled = true;
      EndPeerSession(hostStopped: true);
      Ready.Text = "";
      hostFingerprint = null;
      NextStep.Text = Model.Phase == HostPhase.Failed ? Issue.Message : "PC 주소와 모니터를 확인한 뒤 ‘연결 대기 시작’을 누르세요.";
      ListDevices();
      ClearInvitation();
    }
  }

  private async Task<bool> ConfirmPeer(string name, System.Threading.CancellationToken token)
  {
    var dialog = new ContentDialog
    {
      XamlRoot = Nav.XamlRoot, RequestedTheme = Shell.RequestedTheme,
      Title = "Wi-Fi Direct 연결 요청", Content = name + " 기기의 연결을 허용할까요?",
      PrimaryButtonText = "연결 허용", CloseButtonText = "거부", DefaultButton = ContentDialogButton.Close
    };
    using var cancel = token.Register(() => DispatcherQueue.TryEnqueue(() => dialog.Hide()));
    return await dialog.ShowAsync() == ContentDialogResult.Primary && !token.IsCancellationRequested;
  }
  private void Report(HostEvent hostEvent)
  {
    var message = hostEvent.Message;
    if (hostEvent.Kind == HostEventKind.CommandHelp)
    {
      return;
    }

    if (hostEvent.Kind == HostEventKind.WirelessError)
    {
      Error(message);
    }
    else if (hostEvent.Kind == HostEventKind.WirelessWaiting)
    {
      NextStep.Text = message;
      Model.ShowPhase(HostPhase.Waiting, "무선 연결 대기 중");
    }
    else if (hostEvent.Kind == HostEventKind.Ready)
    {
      hostFingerprint = hostEvent.Fingerprint;
      Ready.Text = $"PC {Environment.MachineName} · {listeningAddress}\n세션 {hostEvent.SessionPort} · 등록 {hostEvent.PairingPort}\nPC 지문 {hostFingerprint}";
      NextStep.Text = "처음이라면 ‘기기 초대’를 누르세요. 이미 등록한 태블릿에서는 ‘연결’을 누르세요.";
      Model.ShowPhase(HostPhase.Waiting, "연결 대기 중");
      Invite.IsEnabled = true;
      ListDevices();
    }
    else if (hostEvent.Kind == HostEventKind.Invitation)
    {
      ClearInvitation();
      expires = DateTimeOffset.UtcNow.AddMinutes(2);
      NextStep.Text = "태블릿에서 ‘PC 초대 QR 스캔’을 누르고 이 코드를 비추세요. 카메라를 사용할 수 없으면 ‘연결 방식 변경’에서 아래 정보를 입력하세요.";
      ShowQr(hostEvent.Token!);
      Pairing.Text = "일회용 비밀 · " + hostEvent.Token!;
      return;
    }
    else if (hostEvent.Kind == HostEventKind.ApprovalRequested)
    {
      candidate = hostEvent.Fingerprint;
      InviteQr.Visibility = Visibility.Collapsed;
      SetQr(InviteQr, null);
      NextStep.Text = "태블릿 화면에 표시된 기기 지문이 아래와 같으면 ‘지문 확인 후 승인’을 누르세요.";
      Pairing.Text = "태블릿의 기기 지문과 대조하세요.\n" + candidate;
      Approve.IsEnabled = true;
      return;
    }
    else if (hostEvent.Kind is HostEventKind.Registered or HostEventKind.RegistrationDeclined or HostEventKind.Revoked)
    {
      ClearInvitation();
      Pairing.Text = message;
      ListDevices();
      NextStep.Text = hostEvent.Kind == HostEventKind.Registered ? "태블릿이 자동으로 연결됩니다. 태블릿에서 사용할 작업을 선택하세요." : "태블릿을 등록하려면 PC에서 ‘기기 초대’를 다시 누르세요.";
    }
    else if (hostEvent.Kind == HostEventKind.Authenticating)
    {
      Model.ShowPhase(HostPhase.Authenticating, $"연결 중 · {Route.SelectedItem}");
    }
    else if (hostEvent.Kind == HostEventKind.ConnectionError)
    {
      if (!Model.PeerOnline && Model.Phase != HostPhase.Disconnected)
      {
        Model.ShowPhase(HostPhase.Failed, "연결 실패");
      }

      Error(message);
    }
    else if (hostEvent.Kind == HostEventKind.VersionMismatch)
    {
      if (!Model.PeerOnline && Model.Phase != HostPhase.Disconnected)
      {
        Model.ShowPhase(HostPhase.Failed, "버전 불일치");
      }

      Issue.Message = message;
      Issue.IsOpen = true;
    }
    else if (hostEvent.Kind == HostEventKind.Connected)
    {
      Model.ShowPhase(HostPhase.Connected, "연결됨");
      NextStep.Text = "태블릿에서 ‘캔버스’ 또는 ‘디지타이저’를 선택하세요.";
      Issue.IsOpen = false;
    }
    else if (hostEvent.Kind == HostEventKind.Disconnected)
    {
      EndPeerSession(hostStopped: false);
    }
    if (hostEvent.Kind == HostEventKind.Ready)
    {
      message = "호스트 준비";
    }

    Log(message);
  }
  private void EndPeerSession(bool hostStopped)
  {
    navigationSession = null;
    Workspace.SetCanvasActive(false);
    Model.PeerDisconnected(hostStopped);
    SetSyncState("오프라인");
  }

  private HostStartSettings? ReadStartSettings()
  {
    var address = Address.SelectedItem as HostAddress;
    var monitor = Target.SelectedItem as PenMonitor;
    var issues = new List<string>();
    Control? first = null;
    void Invalid(Control field, string message)
    {
      if (field == SessionPortInput || field == PairingPortInput)
      {
        Ports.IsExpanded = true;
      }
      first ??= field;
      issues.Add(message);
    }
    if (Route.SelectedIndex < 0) Invalid(Route, "연결 방식을 선택해 주세요.");
    if (SelectedRoute != ConnectionRoute.Direct && address == null)
      Invalid(Address, "PC 대기 주소를 선택해 주세요. 주소가 없으면 네트워크 연결을 확인하고 목록을 새로 고치세요.");
    if (!ushort.TryParse(SessionPortInput.Text, out var sessionPort) || sessionPort == 0)
      Invalid(SessionPortInput, "세션 포트에 1부터 65535 사이의 숫자를 입력해 주세요.");
    if (!ushort.TryParse(PairingPortInput.Text, out var pairingPort) || pairingPort == 0)
      Invalid(PairingPortInput, "등록 포트에 1부터 65535 사이의 숫자를 입력해 주세요.");
    else if (sessionPort == pairingPort)
      Invalid(PairingPortInput, "등록 포트는 세션 포트와 다른 번호를 입력해 주세요.");
    if (monitor == null)
      Invalid(Target, "펜 입력을 받을 모니터를 선택해 주세요.");
    else if (!monitor.Current())
      Invalid(Target, "선택한 모니터를 찾을 수 없습니다. 목록을 새로 고친 뒤 다시 선택해 주세요.");
    if (issues.Count > 0)
    {
      first?.Focus(FocusState.Programmatic);
      ShowStartError(string.Join("\n", issues));
      return null;
    }
    return new(address, monitor!, sessionPort, pairingPort);
  }

  private void ShowActiveMode(string mode)
  {
    Model.Mode = "활성 모드 · " + (mode switch { "Canvas" => "캔버스", "Digitizer" => "디지타이저", _ => mode });
    Workspace.SetCanvasActive(mode == "Canvas");
    if (mode == "Digitizer")
    {
      Calibrate.IsChecked = false;
    }

    if (mode == "Canvas")
    {
      Nav.SelectedItem = CanvasItem;
    }
    else if (mode == "Digitizer")
    {
      Nav.SelectedItem = DigitizerItem;
    }
  }

  private void ShowConnectedPeer(string pin, string name)
  {
    Model.PeerConnected(name, Route.SelectedItem?.ToString());
    Issue.IsOpen = false;
    preferences.LastTablet = pin;
    _ = ShowLibrary(pin);
    SaveSelection();
  }
}
