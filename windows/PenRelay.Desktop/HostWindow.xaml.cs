using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;

using PenRelay.Core;
using PenRelay.Host;

using Microsoft.Graphics.Canvas;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

using QRCoder;

namespace PenRelay.Desktop;

public sealed partial class HostWindow : Window
{
  public HostConnectionViewModel Model { get; } = new();
  private readonly HostPreferences preferences;
  private readonly Queue<string> history = new();
  private DeviceTrust? trust;
  private DeviceTrust RegisteredDevices => trust ??= new DeviceTrust(SessionListener.TrustDirectory);
  private readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromSeconds(1) };
  private readonly Dictionary<string, FrameworkElement> pages;
  private HostSession? session;
  private Task running = Task.CompletedTask;
  private bool editing = true, closing;
  private CanvasOverlay? overlay;
  private readonly AppTrayIcon tray;
  private bool mainDrawing = true, overlayVisible;
  private string? candidate;
  private DateTimeOffset expires;
  private string? hostFingerprint;
  private BitArray[]? directQrMatrix, inviteQrMatrix;

  private PageCatalog? lastCatalog;
  private PageLibrary? navigationSession;
  public HostWindow()
  {
    InitializeComponent();
    AppWindow.SetIcon(Path.Combine(AppContext.BaseDirectory, "Assets", "PenRelay.ico"));
    ExtendsContentIntoTitleBar = true;
    SetTitleBar(TitleDrag);
    AppWindow.TitleBar.PreferredHeightOption = TitleBarHeightOption.Tall;
    WindowBounds.SetMinimum(this, Shell, 720, 520);
    pages = new()
    {
      ["dashboard"] = Dashboard,
      ["digitizer"] = Digitizer,
      ["canvas"] = CanvasPage,
      ["settings"] = Settings,
      ["diagnostics"] = Diagnostics
    };
    PageStore.Children.Clear();
    preferences = HostPreferences.Load(out var warning);
    SessionPortInput.Text = preferences.SessionPort.ToString();
    PairingPortInput.Text = preferences.PairingPort.ToString();
    Route.ItemsSource = RouteOptions.Select(option => option.Label).ToArray();
    Route.SelectedIndex = Math.Max(0, Array.FindIndex(RouteOptions, option => option.Route == preferences.Route));
    ThemeChoice.SelectedIndex = Math.Clamp(preferences.Theme, 0, 2);
    CloseChoice.SelectedIndex = preferences.HideOnClose ? 0 : 1;
    MinimizeChoice.SelectedIndex = preferences.HideOnMinimize ? 1 : 0;
    MinimizeCard.Visibility = preferences.HideOnClose ? Visibility.Collapsed : Visibility.Visible;
    Rotation.SelectedIndex = Math.Clamp(preferences.QuarterTurns, 0, 3);
    Aspect.IsChecked = preferences.KeepAspect;
    ApplyTheme();
    LoadLists();
    if (preferences.MonitorId != null)
    {
      NextStep.Text = "지난번 연결 방식과 모니터를 확인하고 ‘연결 대기 시작’을 누르세요. 등록한 태블릿에서 ‘연결’과 사용할 모드를 선택하면 됩니다.";
    }

    editing = false;
    Nav.SelectedItem = Nav.MenuItems[0];
    Workspace.NavigationRequested += ChooseCanvas;
    Workspace.OverlayRequested += ToggleOverlay;
    Workspace.ViewChanged += MirrorCanvas;
    Workspace.Attach(this, synced: true);
    if (preferences.LastTablet is { Length: 64 } pin && pin.All(char.IsAsciiHexDigit))
    {
      _ = ShowLibrary(pin);
    }
    else
    {
      SetSyncState("오프라인");
    }

    if (preferences.HasSuccessfulSession)
    {
      DispatcherQueue.TryEnqueue(() => StartHost(this, new RoutedEventArgs()));
    }

    timer.Tick += (_, _) =>
    {
      if (session != null)
      {
        Model.Diagnostic = session.Telemetry.Summary();
      }

      if (expires != default && DateTimeOffset.UtcNow >= expires)
      {
        ClearInvitation();
        NextStep.Text = "초대 시간이 지났습니다. PC에서 ‘기기 초대’를 다시 누르고 새 QR 코드를 스캔하세요.";
      }
    };
    timer.Start();
    tray = new AppTrayIcon(WinRT.Interop.WindowNative.GetWindowHandle(this), RestoreMainWindow, () => DispatcherQueue.TryEnqueue(ExitApplication));
    tray.MinimizeToTray = () => !closing && !preferences.HideOnClose && preferences.HideOnMinimize && HideMainToTray();
    AppWindow.Changed += (_, _) => UpdateCanvasVisibility();
    AppWindow.Closing += (_, args) =>
    {
      if (closing && running.IsCompleted) return;
      args.Cancel = true;
      if (closing) return;
      if (!preferences.HideOnClose || !HideMainToTray())
      {
        DispatcherQueue.TryEnqueue(ExitApplication);
      }
    };
    Closed += (_, _) =>
    {
      tray.Dispose();
      trust?.Dispose();
      libraryGeneration++;
      timer.Stop();
      overlay?.Close();
      Workspace.Viewer.Detach();
    };
    if (warning != null)
    {
      Error(warning);
    }
  }
  private bool HideMainToTray()
  {
    if (!tray.EnsureRegistered()) return false;
    AppWindow.Hide();
    UpdateCanvasVisibility();
    return true;
  }

  internal void RestoreMainWindow()
  {
    if (closing) return;
    AppWindow.Show();
    if (AppWindow.Presenter is OverlappedPresenter { State: OverlappedPresenterState.Minimized } presenter)
    {
      presenter.Restore();
    }
    Activate();
    AppTrayIcon.SetForegroundWindow(WinRT.Interop.WindowNative.GetWindowHandle(this));
    UpdateCanvasVisibility();
  }

  private async void ExitApplication()
  {
    if (closing) return;
    closing = true;
    session?.Stop();
    await running;
    Close();
  }

  private static bool CanShow(Window window) => window.AppWindow.IsVisible &&
    window.AppWindow.Presenter is not OverlappedPresenter { State: OverlappedPresenterState.Minimized };

  private void UpdateCanvasVisibility()
  {
    if (closing || Workspace == null) return;
    bool main = CanShow(this) && ReferenceEquals(Pages.Content, CanvasPage);
    bool floating = overlay != null && CanShow(overlay);
    bool visible = (main && mainDrawing) || floating;
    if (session != null) session.Replica.ViewVisible = visible;
    overlay?.Viewer.SetRenderingEnabled(floating);
    Workspace.SetPresentationVisibility(main, visible);
    if (floating && !overlayVisible) MirrorCanvas();
    overlayVisible = floating;
  }

  private void Navigate(NavigationView sender, NavigationViewSelectionChangedEventArgs args)
  {
    if (args.SelectedItem is not NavigationViewItem item || pages == null)
    {
      return;
    }

    Pages.Content = pages[(string)item.Tag];
    UpdateCanvasVisibility();
    if (item.Tag as string == "settings")
    {
      ShowAdbLocation();
      ListDevices();
    }
  }
  private void GoDashboard(object sender, RoutedEventArgs e) => Nav.SelectedItem = Nav.MenuItems[0];
  private async void Recover(object sender, RoutedEventArgs e)
  {
    session?.Stop();
    await running;
    Nav.SelectedItem = Nav.MenuItems[0];
    LoadLists();
    Issue.IsOpen = false;
    Route.Focus(FocusState.Programmatic);
  }
  private async void RetryHost(object sender, RoutedEventArgs e)
  {
    session?.Stop();
    await running;
    StartHost(sender, e);
  }
  private string? listeningAddress;
  private static readonly (ConnectionRoute Route, string Label)[] RouteOptions =
  [
    (ConnectionRoute.Wifi, "Wi-Fi (같은 공유기)"),
    (ConnectionRoute.Direct, "Wi-Fi Direct (PC 직접 연결)"),
    (ConnectionRoute.Reverse, "USB ADB (USB 디버깅)"),
    (ConnectionRoute.Tether, "USB 테더링 (USB 네트워크)")
  ];
  private ConnectionRoute SelectedRoute => Route.SelectedIndex < 0 ? ConnectionRoute.Wifi : RouteOptions[Route.SelectedIndex].Route;
  private void LoadLists()
  {
    bool before = editing;
    editing = true;
    try
    {
      var monitors = PenMonitor.List();
      Target.ItemsSource = monitors;
      var previous = monitors.FirstOrDefault(m => m.Identity == preferences.MonitorId && m.Name == preferences.MonitorName);
      Target.SelectedItem = previous ?? (preferences.MonitorId == null ? monitors.FirstOrDefault() : null);
      var addresses = SelectedRoute == ConnectionRoute.Direct ? new List<HostAddress>() : HostAddresses.List(SelectedRoute);
      Address.Visibility = SelectedRoute == ConnectionRoute.Direct ? Visibility.Collapsed : Visibility.Visible;
      Address.ItemsSource = addresses;
      var saved = SelectedRoute == ConnectionRoute.Tether ? preferences.TetherAddress : preferences.WifiAddress;
      Address.SelectedItem = addresses.FirstOrDefault(a => a.Ip == saved) ?? addresses.FirstOrDefault();
      Model.Route = "연결 방식 · " + Route.SelectedItem;
      RouteHelp.Text = SelectedRoute switch
      {
        ConnectionRoute.Direct => "대기를 시작한 뒤 태블릿에서 PC 연결 QR을 스캔하거나 연결 코드를 직접 입력하세요.",
        ConnectionRoute.Reverse => "USB 디버깅을 승인한 태블릿 한 대를 연결하세요. 앱이 ADB 포트 두 개를 관리합니다.",
        ConnectionRoute.Tether => "태블릿에서 USB 테더링을 켜고 USB 어댑터의 IPv4 주소를 선택하세요.",
        _ => "같은 네트워크의 태블릿에서 접속할 수 있는 PC 주소를 선택하세요."
      };
      Model.Monitor = ScreenName.Text = Target.SelectedItem?.ToString() ?? "대상 모니터를 선택하세요.";
    }
    catch (Exception ex)
    {
      Error(ex.Message);
    }
    finally
    {
      editing = before;
    }
  }
  private void RefreshLists(object sender, RoutedEventArgs e) => LoadLists();
  private void RouteChanged(object sender, SelectionChangedEventArgs e)
  {
    if (editing)
    {
      return;
    }

    LoadLists();
  }
  private void SelectionEdited(object sender, SelectionChangedEventArgs e)
  {
    if (editing)
    {
      return;
    }

    Model.Monitor = ScreenName.Text = Target.SelectedItem?.ToString() ?? "대상 모니터를 선택하세요.";
  }
  private void SaveSelection()
  {
    preferences.Route = SelectedRoute;
    preferences.HasSuccessfulSession = true;
    if (Target.SelectedItem is PenMonitor target)
    {
      preferences.MonitorId = target.Identity;
      preferences.MonitorName = target.Name;
      ScreenName.Text = target.ToString();
    }
    if (Address.SelectedItem is HostAddress a)
    {
      if (SelectedRoute == ConnectionRoute.Wifi)
      {
        preferences.WifiAddress = a.Ip;
      }

      if (SelectedRoute == ConnectionRoute.Tether)
      {
        preferences.TetherAddress = a.Ip;
      }
    }
    Save();
  }
  private void ThemeChanged(object sender, SelectionChangedEventArgs e)
  {
    if (editing)
    {
      return;
    }

    preferences.Theme = ThemeChoice.SelectedIndex;
    ApplyTheme();
    Save();
  }
  private void CloseChoiceChanged(object sender, SelectionChangedEventArgs e)
  {
    if (editing) return;
    preferences.HideOnClose = CloseChoice.SelectedIndex == 0;
    MinimizeCard.Visibility = preferences.HideOnClose ? Visibility.Collapsed : Visibility.Visible;
    Save();
  }
  private void MinimizeChoiceChanged(object sender, SelectionChangedEventArgs e)
  {
    if (editing) return;
    preferences.HideOnMinimize = MinimizeChoice.SelectedIndex == 1;
    Save();
  }
  private void ApplyTheme()
  {
    Shell.RequestedTheme = (ElementTheme)ThemeChoice.SelectedIndex;
    if (overlay?.Content is FrameworkElement root)
    {
      root.RequestedTheme = Shell.RequestedTheme;
    }
  }
  private void Save()
  {
    try
    {
      preferences.Save();
    }
    catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
    {
      Error("설정 저장 실패 · " + ex.Message);
    }
  }
  private void MappingChanged(object sender, SelectionChangedEventArgs e) => SaveMapping();
  private void MappingEdited(object sender, RoutedEventArgs e) => SaveMapping();
  private void SaveMapping()
  {
    if (editing)
    {
      return;
    }

    preferences.KeepAspect = Aspect.IsChecked == true;
    preferences.QuarterTurns = Rotation.SelectedIndex;
    Save();
  }
  private void ShowAdbLocation()
  {
    var selected = preferences.AdbPath;
    try
    {
      var path = UsbPortBridge.ResolveAdb(selected);
      AdbLocation.Text = (string.IsNullOrWhiteSpace(selected) ? "자동 검색 · " : "선택한 파일 · ") + path;
    }
    catch (FileNotFoundException)
    {
      AdbLocation.Text = string.IsNullOrWhiteSpace(selected)
        ? "adb.exe를 찾을 수 없습니다. 파일을 선택하세요."
        : $"선택한 파일을 찾을 수 없습니다 · {selected}";
    }
  }
  private async void ChooseAdb(object sender, RoutedEventArgs e)
  {
    try
    {
      var picker = new Windows.Storage.Pickers.FileOpenPicker();
      WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
      picker.FileTypeFilter.Add(".exe");
      var file = await picker.PickSingleFileAsync();
      if (file == null)
      {
        return;
      }

      if (!file.Name.Equals("adb.exe", StringComparison.OrdinalIgnoreCase))
      {
        Error("Android Platform Tools의 adb.exe를 선택하세요.");
        return;
      }
      preferences.AdbPath = file.Path;
      ShowAdbLocation();
      Save();
    }
    catch (Exception ex)
    {
      Error(ex.Message);
    }
  }
  private void Log(string message)
  {
    if (history.Count == 16)
    {
      history.Dequeue();
    }

    history.Enqueue($"{DateTime.Now:HH:mm:ss}  {message}");
    History.Text = string.Join("\n", history.Reverse());
  }
  private void Error(string message)
  {
    Issue.Message = Route.SelectedItem + " · " + message + "\nPC에서 연결 방식·주소·모니터를 확인하고 태블릿에서 같은 연결 방식을 선택하세요.";
    Issue.IsOpen = true;
  }
  private void ToggleOverlay(object sender, RoutedEventArgs e)
  {
    if (overlay != null)
    {
      overlay.Close();
      return;
    }
    overlay = new(session?.Replica, Workspace);
    overlay.NavigationRequested += ChooseCanvas;
    overlay.AppWindow.Changed += (_, _) => UpdateCanvasVisibility();
    overlay.DrawingVisibilityChanged += visible =>
    {
      mainDrawing = visible;
      Workspace.ShowDrawing(visible);
      UpdateCanvasVisibility();
    };
    MirrorCanvas();
    ((FrameworkElement)overlay.Content).RequestedTheme = Shell.RequestedTheme;
    overlay.Closed += (_, _) =>
    {
      overlay = null;
      mainDrawing = true;
      Workspace.ShowDrawing(true);
      Workspace.SetOverlayOpen(false);
      UpdateCanvasVisibility();
    };
    overlay.Activate();
    UpdateCanvasVisibility();
    Workspace.SetOverlayOpen(true);
  }
  private void ConnectionsResized(object sender, SizeChangedEventArgs e)
  {
    bool wide = e.NewSize.Width >= 700;
    Connections.ColumnSpacing = wide ? 16 : 0;
    InviteColumn.Width = wide ? new GridLength(.82, GridUnitType.Star) : new GridLength(0);
    Grid.SetColumn(InvitationPanel, wide ? 1 : 0);
    Grid.SetRow(InvitationPanel, wide ? 0 : 1);
  }
}
