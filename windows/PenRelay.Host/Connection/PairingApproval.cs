namespace PenRelay.Host;

// 등록을 요청한 기기 하나의 지문을 PC 사용자에게 보이고 승인 여부를 기다린다.
internal sealed class PairingApproval(Action<HostEvent> report)
{
  private readonly object gate = new();
  private string? candidate;
  private TaskCompletionSource<bool>? decision;

  public async Task<bool> Confirm(string pin, CancellationToken token)
  {
    var answer = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
    lock (gate) { candidate = pin; decision = answer; }
    report(HostEvent.ApprovalRequested(pin));
    try { return await answer.Task.WaitAsync(token); }
    finally { lock (gate) { if (decision == answer) { decision = null; candidate = null; } } }
  }

  public void Approve(string? pin)
  {
    lock (gate)
    {
      if (pin != null && candidate == pin) decision?.TrySetResult(true);
      else report(new(HostEventKind.Notice, "승인 대기 지문 불일치"));
    }
  }

  public void Decline()
  {
    lock (gate) decision?.TrySetResult(false);
  }
}
