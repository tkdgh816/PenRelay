using System;
using System.ComponentModel;
using System.Runtime.CompilerServices;


namespace PenRelay.Desktop;

internal enum HostPhase { Stopped, Waiting, Authenticating, Connected, Disconnected, Failed }

public sealed class HostConnectionViewModel : INotifyPropertyChanged
{
  public event PropertyChangedEventHandler? PropertyChanged;
  private string state = "호스트가 중지되어 있습니다.", peer = "연결된 태블릿 없음", mode = "대기",
      document = "태블릿에서 캔버스 모드를 시작하면 여기에 표시됩니다.", diagnostic = "수신한 펜 표본이 없습니다.";
  private string connection = "연결 안 됨", route = "Wi-Fi";
  public string Connection { get => connection; set => Set(ref connection, value); }
  public string Route { get => route; set => Set(ref route, value); }
  public string State { get => state; private set => Set(ref state, value); }
  internal HostPhase Phase { get; private set; }
  internal bool PeerOnline { get; private set; }

  internal void ShowPhase(HostPhase phase, string label)
  {
    Phase = phase;
    State = label;
  }

  internal void PeerConnected(string name, string? routeLabel)
  {
    PeerOnline = true;
    Connection = "연결됨";
    Peer = name;
    ShowPhase(HostPhase.Connected, $"연결됨 · {name} · {routeLabel}");
  }

  internal void PeerDisconnected(bool hostStopped)
  {
    PeerOnline = false;
    Connection = "연결 안 됨";
    Peer = "연결된 태블릿 없음";
    Mode = "대기";
    if (!hostStopped || Phase != HostPhase.Failed) ShowPhase(HostPhase.Disconnected, "연결 끊김");
  }

  private string monitor = "모니터를 선택하세요.";
  public string Monitor { get => monitor; set => Set(ref monitor, value); }
  public string Peer { get => peer; set => Set(ref peer, value); }
  public string Mode { get => mode; set => Set(ref mode, value); }
  public string Document { get => document; set => Set(ref document, value); }
  public string Diagnostic { get => diagnostic; set => Set(ref diagnostic, value); }
  private void Set(ref string field, string value, [CallerMemberName] string? name = null)
  {
    if (field == value)
    {
      return;
    }

    field = value;
    PropertyChanged?.Invoke(this, new(name));
  }

}
