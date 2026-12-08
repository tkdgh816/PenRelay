using System;
using System.Net;
using System.Threading;
using System.Threading.Channels;
using System.Threading.Tasks;

using PenRelay.Core;
using PenRelay.Host;

namespace PenRelay.Desktop;

internal sealed class HostSession
{
  private readonly DeviceTrust trust;
  public CanvasReplica Replica { get; } = new();
  private readonly HostSessionBindings bindings;
  public HostTelemetry Telemetry => bindings.Telemetry;
  public int SessionPort { get; }
  public int PairingPort { get; }
  private readonly Channel<HostCommand> commands = Channel.CreateUnbounded<HostCommand>();
  private readonly CancellationTokenSource stop = new();
  public HostSession(Action<string> modeChanged, Action<string, string, bool> connected, PenMappingOptions mapping,
      Func<string, PageLibrary> openLibrary, int sessionPort, int pairingPort, DeviceTrust trust)
  {
    this.trust = trust;
    SessionPort = sessionPort;
    PairingPort = pairingPort;
    int calibrationPending = mapping.Calibrate ? 1 : 0;
    bindings = new()
    {
      ModeChanged = modeChanged,
      PeerConnected = connected,
      OpenLibrary = openLibrary,
      Mapping = () => mapping with { Calibrate = Interlocked.Exchange(ref calibrationPending, 0) != 0 }
    };
  }
  public void RequestInvitation() => commands.Writer.TryWrite(new(HostCommandKind.Invite));
  public void ApproveDevice(string fingerprint) => commands.Writer.TryWrite(new(HostCommandKind.Approve, fingerprint));
  public void Stop()
  {
    commands.Writer.TryComplete();
    stop.Cancel();
  }
  public CancellationToken Token => stop.Token;
  public async Task Serve(IPAddress address, PenMonitor monitor, Action<HostEvent> report, CancellationToken token)
  {
    async Task<HostCommand?> Read()
    {
      try { return await commands.Reader.ReadAsync(token); }
      catch (ChannelClosedException) { return null; }
      catch (OperationCanceledException) when (token.IsCancellationRequested) { return null; }
    }
    using var identity = SessionListener.OpenHostIdentity();
    await SessionListener.Serve(trust, address, SessionPort, PairingPort, identity, monitor, Replica, Read, report, bindings);
  }

  public async Task Run(ConnectionRoute route, IPAddress address, PenMonitor monitor, string? adbPath, Action<HostEvent> report)
  {
    UsbPortBridge? bridge = null;
    Task watch = Task.CompletedTask;
    try
    {
      if (route == ConnectionRoute.Reverse)
      {
        bridge = new(adbPath, SessionPort, PairingPort);
        await bridge.Ensure();
        watch = bridge.Monitor(stop.Token, report);
      }
      if (!stop.IsCancellationRequested)
      {
        await Serve(address, monitor, report, stop.Token);
      }
    }
    finally
    {
      stop.Cancel();
      try
      {
        await watch;
      }
      catch (OperationCanceledException) { }
      if (bridge != null)
      {
        await bridge.Close();
      }
    }
  }
}
