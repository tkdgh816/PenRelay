namespace PenRelay.Host;

public enum HostEventKind
{
  Ready, Invitation, ApprovalRequested, Registered, RegistrationDeclined, Revoked,
  Authenticating, Connected, Disconnected, ConnectionError, VersionMismatch, WirelessWaiting, WirelessError, CommandHelp, Notice
}

public sealed record HostEvent(HostEventKind Kind, string Message)
{
  public string? Fingerprint { get; private init; }
  public string? Token { get; private init; }
  public int SessionPort { get; private init; }
  public int PairingPort { get; private init; }

  public static HostEvent Ready(int sessionPort, int pairingPort, string fingerprint) =>
    new(HostEventKind.Ready, $"준비 {sessionPort} {pairingPort} {fingerprint}")
      { SessionPort = sessionPort, PairingPort = pairingPort, Fingerprint = fingerprint };
  public static HostEvent Invitation(string token) => new(HostEventKind.Invitation, $"초대 {token}") { Token = token };
  public static HostEvent ApprovalRequested(string fingerprint) =>
    new(HostEventKind.ApprovalRequested, $"승인대기 {fingerprint}") { Fingerprint = fingerprint };
}

public enum HostCommandKind { Invite, Approve, Cancel, List, Disconnect, Pause, Resume, Revoke, Unknown }
public sealed record HostCommand(HostCommandKind Kind, string? Fingerprint = null);
