using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using PenRelay.Core;

namespace PenRelay.Host;

[System.Runtime.Versioning.SupportedOSPlatform("windows")]
public static class SessionListener
{
  public static string TrustDirectory => Path.Combine(Environment.GetFolderPath(
    Environment.SpecialFolder.LocalApplicationData), "PenRelay", "trust");

  public static async Task Serve(DeviceTrust trust, IPAddress address, int sessionPort, int pairPort, X509Certificate2 identity, PenMonitor? target, CanvasReplica? replica, Func<Task<HostCommand?>> read, Action<HostEvent> report, HostSessionBindings? bindings = null, Action<Frame>? afterCanvasFrame = null)
  {
    if (address.Equals(IPAddress.Any) || address.Equals(IPAddress.IPv6Any))
      throw new ArgumentException("대기할 PC의 개별 LAN 주소를 지정하세요.");
    var transport = new TrustedConnections(trust, identity);
    using var stop = new CancellationTokenSource();
    using var sessions = new TcpListener(address, sessionPort);
    using var pairs = new TcpListener(address, pairPort);
    void StartListener(TcpListener listener, string label, int port)
    {
      try { listener.Start(); }
      catch (SocketException ex) when (ex.SocketErrorCode == SocketError.AddressAlreadyInUse)
      {
        throw new IOException($"{label} {port}번은 이미 사용 중입니다. 기기 연결에서 다른 포트를 입력해 주세요.", ex);
      }
      catch (SocketException ex) when (ex.SocketErrorCode == SocketError.AddressNotAvailable)
      {
        throw new IOException($"PC 대기 주소 {address}을(를) 사용할 수 없습니다. 목록을 새로 고친 뒤 주소를 다시 선택해 주세요.", ex);
      }
    }
    StartListener(sessions, "세션 포트", sessionPort);
    StartListener(pairs, "등록 포트", pairPort);
    var gate = new object();
    string? candidate = null;
    TaskCompletionSource<bool>? decision = null;
    TrustedSession? active = null;
    TaskCompletionSource? resume = null;
    bool targetChanged = false;
    async Task<bool> Confirm(string pin, CancellationToken token)
    {
      var answer = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
      lock (gate) { candidate = pin; decision = answer; }
      report(HostEvent.ApprovalRequested(pin));
      try { return await answer.Task.WaitAsync(token); }
      finally { lock (gate) { if (decision == answer) { decision = null; candidate = null; } } }
    }
    async Task Pair(TcpClient socket, CancellationToken token)
    {
      var result = await transport.HandleRegistrationAsync(socket, Confirm, token);
      if (result != TrustedConnections.RegistrationOutcome.StatusChecked)
        report(result == TrustedConnections.RegistrationOutcome.Registered ? new(HostEventKind.Registered, "등록 완료") : new(HostEventKind.RegistrationDeclined, "등록 거부"));
    }
    async Task Session(TcpClient socket, CancellationToken token)
    {
      Task? paused;
      lock (gate) paused = resume?.Task;
      if (paused != null) await paused.WaitAsync(token);
      report(new(HostEventKind.Authenticating, "인증 중"));
      using var session = await transport.AcceptSessionAsync(socket, token);
      lock (gate) active = session;
      report(new(HostEventKind.Connected, "연결 " + session.Id));
      bindings?.PeerConnected?.Invoke(session.PeerFingerprint,session.PeerName);
      void RunSession()
      {
        using var library = bindings?.OpenLibrary?.Invoke(session.PeerFingerprint);
        if (target == null)
        {
          SessionControl.Run(session, stop.Token, replica: replica,
            afterCanvasFrame: replica != null ? afterCanvasFrame : null);
          return;
        }
        var pen = new DigitizerPen(new MonitorPen(target), bindings?.Telemetry is { } telemetry ? telemetry.Observe : null);
        void CheckTarget()
        {
          targetChanged |= !target.Current();
          if (targetChanged) throw new MonitorChangedException();
        }
        void Release(string reason)
        {
          bool held = pen.InContact;
          pen.Reset();
          if (held) report(new(HostEventKind.Notice, "접촉 해제 " + reason));
        }
        try
        {
          void AcceptPen(Frame frame)
          {
            var start = System.Diagnostics.Stopwatch.GetTimestamp();
            pen.Accept(frame);
            bindings?.Telemetry.Batch(System.Diagnostics.Stopwatch.GetElapsedTime(start).TotalMilliseconds);
          }
          try { SessionControl.Run(session, stop.Token, bindings == null ? pen.Accept : AcceptPen, endDigitizer: () => Release("모드 전환"), target: target.Bounds, checkTarget: CheckTarget, replica: replica, modeChanged: bindings?.ModeChanged, mapping: bindings?.Mapping, library: library); }
          finally { Release("세션 종료"); }
        }
        catch (MonitorChangedException) { targetChanged = true; throw; }
      }
      try { await Task.Run(RunSession); }
      finally { replica?.Disconnect(); lock (gate) active = null; report(new(HostEventKind.Disconnected, "종료 " + session.Id)); }
    }
    async Task Listen(TcpListener listener, Func<TcpClient, CancellationToken, Task> handle, TimeSpan limit)
    {
      while (!stop.IsCancellationRequested)
      {
        try
        {
          using var socket = await listener.AcceptTcpClientAsync(stop.Token);
          using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop.Token);
          timeout.CancelAfter(limit);
          await handle(socket, timeout.Token);
        }
        catch (ProtocolVersionException error)
        { if (!stop.IsCancellationRequested) report(new(HostEventKind.VersionMismatch, error.Message)); }
        catch (Exception error) when (error is IOException or SocketException or OperationCanceledException
          or ObjectDisposedException or System.Security.Authentication.AuthenticationException
          or InvalidDataException or System.Text.Json.JsonException or KeyNotFoundException or InvalidOperationException
          or Microsoft.Data.Sqlite.SqliteException or FormatException or UnauthorizedAccessException or System.ComponentModel.Win32Exception)
        { if (!stop.IsCancellationRequested) report(new(HostEventKind.ConnectionError, $"연결 정리 {error.GetType().Name} {error.Message}")); }
      }
    }
    var accepting = Task.WhenAll(Listen(sessions, Session, TimeSpan.FromSeconds(5)),
      Listen(pairs, Pair, TimeSpan.FromSeconds(125)));
    report(HostEvent.Ready(((IPEndPoint)sessions.LocalEndpoint).Port, ((IPEndPoint)pairs.LocalEndpoint).Port, TrustedConnections.Fingerprint(identity)));
    report(new(HostEventKind.CommandHelp, "명령: invite, approve <기기 지문>, cancel, list, disconnect, revoke <지문>, stop"));
    try
    {
      while (await read() is { } command)
      {
        switch (command.Kind)
        {
          case HostCommandKind.Invite:
            lock (gate) decision?.TrySetResult(false);
            report(HostEvent.Invitation(Convert.ToBase64String(trust.OpenPairing().Secret)));
            break;
          case HostCommandKind.Approve:
            var pin = command.Fingerprint;
            lock (gate)
            {
              if (pin != null && candidate == pin) decision?.TrySetResult(true);
              else report(new(HostEventKind.Notice, "승인 대기 지문 불일치"));
            }
            break;
          case HostCommandKind.Cancel:
            trust.CancelPairing();
            lock (gate) decision?.TrySetResult(false);
            break;
          case HostCommandKind.List: foreach (var key in trust.RegisteredKeys()) report(new(HostEventKind.Notice, "기기 " + key)); break;
          case HostCommandKind.Disconnect: lock (gate) active?.Dispose(); break;
          case HostCommandKind.Pause when replica != null:
            lock (gate) {
              resume ??= new(TaskCreationOptions.RunContinuationsAsynchronously);
              active?.Dispose();
            }
            break;
          case HostCommandKind.Resume when replica != null:
            lock (gate) { resume?.TrySetResult(); resume = null; }
            break;
          case HostCommandKind.Revoke: report(trust.Revoke(command.Fingerprint!) ? new(HostEventKind.Revoked, "폐기 완료") : new(HostEventKind.Notice, "등록되지 않은 키")); break;
          default: report(new(HostEventKind.Notice, "알 수 없는 명령")); break;
        }
      }
    }
    finally { trust.CancelPairing(); stop.Cancel(); await accepting; }
  }

  public static X509Certificate2 OpenHostIdentity(string name = "PenRelay.Host.v1")
  {
    var provider = CngProvider.MicrosoftSoftwareKeyStorageProvider;
    using var key = CngKey.Exists(name, provider) ? CngKey.Open(name, provider) :
      CngKey.Create(CngAlgorithm.ECDsaP256, name, new CngKeyCreationParameters
      { Provider = provider, ExportPolicy = CngExportPolicies.None, KeyUsage = CngKeyUsages.Signing });
    using var signing = new ECDsaCng(key);
    var request = new CertificateRequest("CN=Pen Relay", signing, HashAlgorithmName.SHA256);
    return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddYears(1));
  }
}
