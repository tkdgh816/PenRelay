using PenRelay.Core;

namespace PenRelay.Host;

public sealed class HostSessionBindings
{
    public HostTelemetry Telemetry { get; } = new();
    public Action<string>? ModeChanged { get; init; }
    public Action<string,string,bool>? PeerConnected { get; init; }
    public Func<string,PageLibrary>? OpenLibrary { get; init; }
    public Func<PenMappingOptions>? Mapping { get; init; }
}
