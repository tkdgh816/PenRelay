using System.Diagnostics;
using System.Globalization;
using System.Text.Json;

namespace PenRelay.Core;

public sealed record PenMappingOptions(string MonitorKey, bool KeepAspect, int QuarterTurns, bool Calibrate, string? MonitorName = null);

// 세션이 모드별 프레임을 넘길 곳. 호스트가 가진 것만 채운다.
public sealed record SessionRoutes
{
  public Action<Frame>? Digitizer { get; init; }
  // Replica가 없을 때 캔버스 프레임을 받는다.
  public Action<Frame>? Canvas { get; init; }
  public Action? EndDigitizer { get; init; }
  public ScreenRect? Target { get; init; }
  public Action? CheckTarget { get; init; }
  public CanvasReplica? Replica { get; init; }
  public Action<Frame>? AfterCanvasFrame { get; init; }
  public Action<string>? ModeChanged { get; init; }
  public Func<PenMappingOptions>? Mapping { get; init; }
  public PageLibrary? Library { get; init; }
}

// P1 제어 채널은 입력 주입기나 캔버스 처리기를 소유하지 않는다.
public sealed class SessionControl
{
  private readonly TrustedSession session;
  private readonly SessionRoutes routes;
  // 보관함 없이 실시간 화면만 받는 시험용 호스트는 창 표시 여부로 송신을 멈추지 않는다.
  private readonly bool controlsVisibility;
  private long lastPing = Stopwatch.GetTimestamp();
  private ulong epoch;
  private string? activeMode;
  private bool liveCanvas = true;
  // 프레임 하나를 받는 동안 모은 결과. 수신을 마친 뒤 순서대로 내보낸다.
  private Frame? control;
  private CanvasReply? reply;
  private Frame? acceptedCanvas;

  private SessionControl(TrustedSession session, SessionRoutes routes)
  {
    this.session = session;
    this.routes = routes;
    controlsVisibility = routes.Library != null && routes.Replica != null;
  }

  public static void Run(TrustedSession session, CancellationToken cancellation, SessionRoutes? routes = null) =>
    new SessionControl(session, routes ?? new()).Serve(cancellation);

  private void Serve(CancellationToken cancellation)
  {
    using var stop = cancellation.Register(session.Dispose);
    using var watchdog = new Timer(_ =>
    {
      if (Stopwatch.GetElapsedTime(Interlocked.Read(ref lastPing)) >= TimeSpan.FromSeconds(3))
        session.Dispose();
    }, null, 100, 100);
    using (session)
    {
      if (routes.Library is { } library)
        session.Send(FrameKind.PageReply, JsonSerializer.SerializeToUtf8Bytes(new { ready = true, strokeSync = library.Position, pc = Environment.MachineName }));
      while (!cancellation.IsCancellationRequested)
      {
        control = null;
        reply = null;
        acceptedCanvas = null;
        if (!session.Receive(Dispatch)) return;
        SendPendingReplies();
        if (control == null) continue;
        if (control.Kind == FrameKind.Close) return;
        AnswerControl(control);
      }
    }
  }

  // 인증된 프레임을 보관함, 현재 모드의 처리기, 제어 처리로 나눈다.
  private void Dispatch(Frame item)
  {
    if (item.Kind is FrameKind.PageList or FrameKind.PageChunk or FrameKind.PageCurrent)
    {
      if (routes.Library == null) throw new InvalidDataException("협상하지 않은 페이지 동기화");
      reply = routes.Library.Accept(item);
      return;
    }
    if (item.Kind is not (FrameKind.PenBatch or FrameKind.StrokePreview or FrameKind.CommitBegin
      or FrameKind.Chunk or FrameKind.CommitEnd))
    {
      control = item;
      return;
    }
    if (!IsCurrentModeEpoch(item, epoch)) return;
    bool pen = item.Kind == FrameKind.PenBatch;
    if (activeMode != (pen ? "Digitizer" : "Canvas")) throw new InvalidDataException("데이터 모드 불일치");
    if (pen) routes.Digitizer?.Invoke(item);
    else if (item.Kind == FrameKind.StrokePreview && !liveCanvas) return;
    else if (routes.Replica != null) { reply = routes.Replica.Accept(item); acceptedCanvas = item; }
    else routes.Canvas?.Invoke(item);
  }

  private void SendPendingReplies()
  {
    if (reply != null) session.Send(reply.Kind, reply.Payload);
    if (routes.Library?.TakeRequest() is string canvasId)
      session.Send(FrameKind.PageReply, JsonSerializer.SerializeToUtf8Bytes(new { select = canvasId }));
    if (acceptedCanvas != null) routes.AfterCanvasFrame?.Invoke(acceptedCanvas);
    if (controlsVisibility && activeMode == "Canvas" && liveCanvas != routes.Replica!.ViewVisible)
    {
      liveCanvas = routes.Replica.ViewVisible;
      routes.Replica.ClearPreviews();
      session.Send(FrameKind.PageReply, JsonSerializer.SerializeToUtf8Bytes(new { epoch = epoch.ToString(CultureInfo.InvariantCulture), liveCanvas }));
    }
  }

  private void AnswerControl(Frame frame)
  {
    using var document = JsonDocument.Parse(frame.Payload);
    var body = document.RootElement;
    switch (frame.Kind)
    {
      case FrameKind.Ping:
        AnswerPing(body);
        break;
      case FrameKind.SetMode:
        ActivateMode(body);
        break;
      default: throw new InvalidDataException("P1에서 처리하지 않는 프레임");
    }
  }

  private void AnswerPing(JsonElement body)
  {
    if (activeMode == "Digitizer") routes.CheckTarget?.Invoke();
    var t2 = Micros();
    var nonce = body.GetProperty("nonce").GetString() ?? throw new InvalidDataException("잘못된 nonce");
    var t1 = body.GetProperty("t1").GetString();
    if (!ulong.TryParse(t1, NumberStyles.None, CultureInfo.InvariantCulture, out _))
      throw new InvalidDataException("잘못된 Ping 시각");
    Interlocked.Exchange(ref lastPing, Stopwatch.GetTimestamp());
    session.Send(FrameKind.Pong, JsonSerializer.SerializeToUtf8Bytes(new { nonce, t1, t2, t3 = Micros() }));
  }

  private void ActivateMode(JsonElement body)
  {
    var mode = body.GetProperty("mode").GetString();
    var epochText = body.GetProperty("modeEpoch").GetString();
    if (mode is not ("Digitizer" or "Canvas") || !session.Modes.Contains(mode) || !ulong.TryParse(epochText, NumberStyles.None,
        CultureInfo.InvariantCulture, out var next) || next <= epoch)
      throw new InvalidDataException("모드 또는 epoch 오류");
    var replica = routes.Replica;
    if (activeMode == "Digitizer") routes.EndDigitizer?.Invoke();
    if (activeMode == "Canvas") replica?.Disconnect();
    if (mode == "Digitizer") routes.CheckTarget?.Invoke();
    epoch = next;
    activeMode = mode;
    liveCanvas = !controlsVisibility || mode != "Canvas" || replica!.ViewVisible;
    var ack = mode == "Digitizer" && routes.Target is ScreenRect screen
      ? JsonSerializer.SerializeToUtf8Bytes(new { mode, modeEpoch = epochText, width = screen.Width, height = screen.Height, mapping = routes.Mapping?.Invoke() })
      : mode == "Canvas"
        ? JsonSerializer.SerializeToUtf8Bytes(new { mode, modeEpoch = epochText, liveCanvas })
        : JsonSerializer.SerializeToUtf8Bytes(new { mode, modeEpoch = epochText });
    session.Send(FrameKind.ModeAck, ack);
    routes.ModeChanged?.Invoke(mode);
    if (mode == "Canvas" && replica != null)
    {
      var request = replica.Start(epochText!);
      session.Send(request.Kind, request.Payload);
    }
  }

  private static bool IsCurrentModeEpoch(Frame item, ulong epoch)
  {
    // 이진 조각은 CanvasReplica가 현재 전송 ID와 오프셋으로 대조한다.
    if (item.Kind == FrameKind.Chunk) return true;
    using var data = JsonDocument.Parse(item.Payload);
    if (!ulong.TryParse(data.RootElement.GetProperty("epoch").GetString(), NumberStyles.None,
        CultureInfo.InvariantCulture, out var frameEpoch) || frameEpoch > epoch)
      throw new InvalidDataException("데이터 epoch 오류");
    return frameEpoch == epoch;
  }

  private static string Micros() =>
    (Stopwatch.GetElapsedTime(0).Ticks / 10).ToString(CultureInfo.InvariantCulture);
}
