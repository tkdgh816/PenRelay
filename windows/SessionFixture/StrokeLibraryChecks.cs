using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text.Json;
using Microsoft.Data.Sqlite;
using PenRelay.Core;

namespace PenRelay.SessionFixture;

// 0.11.0 획 단위 보관함을 세션이 사용하는 PageLibrary 수신 경로로만 검사한다.
internal static class StrokeLibraryChecks
{
  private const int Width = 64, Height = 48;

  private sealed record Ink(Guid Id, uint Color, long Layer, byte[] Body)
  {
    public object[] Row(Guid canvas) => [Id, canvas, Layer, Convert.ToBase64String(SHA256.HashData(Body))];
  }

  // 필압 강도, 브러시, ARGB, 굵기, 필압 적용, 질감, 표본 수, 표본(x·y·필압) 순서다.
  private static Ink Stroke(uint color, long layer)
  {
    var body = new byte[16 + 2 * 12];
    body[0] = 100;
    BinaryPrimitives.WriteUInt32BigEndian(body.AsSpan(2), color);
    BinaryPrimitives.WriteSingleBigEndian(body.AsSpan(6), 3f);
    body[10] = 1;
    BinaryPrimitives.WriteInt32BigEndian(body.AsSpan(12), 2);
    for (int i = 0; i < 2; i++)
    {
      var point = body.AsSpan(16 + i * 12);
      BinaryPrimitives.WriteSingleBigEndian(point, 8f + layer + i * 4);
      BinaryPrimitives.WriteSingleBigEndian(point[4..], 10f);
      BinaryPrimitives.WriteSingleBigEndian(point[8..], .5f);
    }
    return new(Guid.NewGuid(), color, layer, body);
  }

  private sealed class Session : IDisposable
  {
    private readonly PageLibrary library;
    private long navigation;
    public string Position { get; }

    public Session(string folder)
    {
      library = new(folder, _ => { });
      Position = JsonSerializer.Serialize(library.Position);
    }

    public CanvasReply? List(object body) =>
      library.Accept(new(FrameKind.PageList, Guid.Empty, 0, 0, JsonSerializer.SerializeToUtf8Bytes(body)));

    public Guid Begin(Guid canvas, long revision, object cursor, bool reconcile, object? basis = null,
      Dictionary<Guid, string>? titles = null)
    {
      var batch = Guid.NewGuid();
      using var current = JsonDocument.Parse(Position);
      var reply = List(new
      {
        batch,
        pages = new[] { new object[] { canvas, revision, Width, Height } },
        groups = new[] { new { id = canvas, canvases = new[] { canvas } } },
        selected = canvas,
        navSeq = ++navigation,
        titles = titles ?? new Dictionary<Guid, string>(),
        cursor,
        @base = basis ?? current.RootElement,
        reconcile
      });
      Expect(reply == null, "묶음 시작 응답");
      return batch;
    }

    public CanvasReply? Records(Guid batch, params object[][] rows) => List(new { batch, records = rows });
    public CanvasReply? End(Guid batch) => List(new { batch, recordsEnd = true });

    public CanvasReply? Chunk(Ink ink, int offset, int count, byte[]? data = null)
    {
      var source = data ?? ink.Body;
      var part = new byte[24 + count];
      ink.Id.TryWriteBytes(part, true, out _);
      BinaryPrimitives.WriteInt32BigEndian(part.AsSpan(16), offset);
      BinaryPrimitives.WriteInt32BigEndian(part.AsSpan(20), source.Length);
      source.AsSpan(offset, count).CopyTo(part.AsSpan(24));
      return library.Accept(new(FrameKind.PageChunk, Guid.Empty, 0, 0, part));
    }

    public CanvasReply? Whole(Ink ink) => Chunk(ink, 0, ink.Body.Length);
    public void Dispose() => library.Dispose();
  }

  private static void Expect(bool value, string label)
  {
    if (!value) throw new InvalidDataException("획 보관함 · " + label);
  }

  private static void Rejects(Action action, string label)
  {
    try { action(); }
    catch (InvalidDataException) { return; }
    Expect(false, label);
  }

  private static Guid? Requested(CanvasReply? reply)
  {
    if (reply?.Kind != FrameKind.PageReply) return null;
    using var body = JsonDocument.Parse(reply.Payload);
    return body.RootElement.TryGetProperty("stroke", out var id) ? id.GetGuid() : null;
  }

  private static bool Complete(CanvasReply? reply)
  {
    if (reply?.Kind != FrameKind.PageReply) return false;
    using var body = JsonDocument.Parse(reply.Payload);
    return body.RootElement.TryGetProperty("complete", out var done) && done.GetBoolean();
  }

  private static uint[] Colors(InkPage page) => page.Strokes.Select(stroke => stroke.Color).ToArray();

  // 메모리에 남은 표시용 사본이 아니라 디스크에 커밋된 내용을 읽도록 보관함을 복사해서 연다.
  private static uint[] Stored(string folder, out PageVersion version)
  {
    version = PageLibrary.Read(folder)!.Pages.Single();
    SqliteConnection.ClearAllPools();
    var copy = Directory.CreateTempSubdirectory("penrelay-stroke-copy-");
    try
    {
      foreach (var file in Directory.EnumerateFiles(folder, "stroke-library.db*"))
        File.Copy(file, Path.Combine(copy.FullName, Path.GetFileName(file)));
      return Colors(PageLibrary.ReadStoredInk(copy.FullName, version, forThumbnail: true));
    }
    finally
    {
      SqliteConnection.ClearAllPools();
      copy.Delete(true);
    }
  }

  internal static void Run()
  {
    var dir = Directory.CreateTempSubdirectory("penrelay-stroke-");
    try
    {
      var canvas = Guid.NewGuid();
      Ink a = Stroke(0xff000001, 1), b = Stroke(0xff000002, 2), c = Stroke(0xff000003, 3),
        d = Stroke(0xff000004, 4), e = Stroke(0xff000005, 5);
      string book = Guid.NewGuid().ToString();
      object Cursor(string owner, long seq) => new { book = owner, seq, token = Guid.NewGuid().ToString() };
      object first = Cursor(book, 5), second = Cursor(book, 7), third = Cursor(book, 8);
      object other = Cursor(Guid.NewGuid().ToString(), 1);
      static string Wire(object cursor) => JsonSerializer.Serialize(cursor);

      // 1. 빈 보관함의 첫 전체 대조. 조각이 나뉘어 와도 마지막 획까지 받은 뒤에만 게시한다.
      using (var session = new Session(dir.FullName))
      {
        Expect(session.Position == Wire(new { book = "", seq = 0L, token = "" }), "빈 보관함의 시작 커서");
        var batch = session.Begin(canvas, 2, first, reconcile: true);
        Expect(session.Records(batch, a.Row(canvas), b.Row(canvas)) == null, "목록 수신 중 응답");
        Expect(Requested(session.End(batch)) == a.Id, "첫 획 요청");
        Expect(session.Chunk(a, 0, 10) == null, "획 조각 중간 응답");
        Expect(Requested(session.Chunk(a, 10, a.Body.Length - 10)) == b.Id, "다음 획 요청");
        Expect(PageLibrary.Read(dir.FullName) == null, "커밋 전 목록 게시");
        Expect(Complete(session.Whole(b)), "첫 묶음 완료");
      }
      Expect(Stored(dir.FullName, out var version).SequenceEqual([a.Color, b.Color]) && version.Revision == 2,
        "첫 묶음 저장 내용");

      // 2. 커서가 이어지면 바뀐 획만 받는다. 열어 둔 페이지의 표시용 사본도 같은 결과로 갱신한다.
      using (var session = new Session(dir.FullName))
      {
        Expect(session.Position == Wire(first), "첫 묶음 뒤 커서");
        Expect(Colors(PageLibrary.ReadStoredInk(dir.FullName, version)).SequenceEqual([a.Color, b.Color]),
          "표시용 사본 초기 내용");
        var batch = session.Begin(canvas, 4, second, reconcile: false);
        Expect(session.Records(batch, [a.Id], c.Row(canvas)) == null, "변경 목록 수신 중 응답");
        Expect(Requested(session.End(batch)) == c.Id, "추가된 획만 요청");
        Expect(Complete(session.Whole(c)), "변경 묶음 완료");
        var shown = PageLibrary.Read(dir.FullName)!.Pages.Single();
        Expect(shown != version && Colors(PageLibrary.ReadStoredInk(dir.FullName, shown))
          .SequenceEqual([b.Color, c.Color]), "표시용 사본 갱신");
      }
      Expect(Stored(dir.FullName, out version).SequenceEqual([b.Color, c.Color]) && version.Revision == 4,
        "변경 묶음 저장 내용");

      // 3. 삭제를 적용하고 새 획을 받는 도중 연결이 끊기면 직전 커밋으로 돌아간다.
      using (var session = new Session(dir.FullName))
      {
        var batch = session.Begin(canvas, 5, third, reconcile: false);
        session.Records(batch, [b.Id], d.Row(canvas));
        Expect(Requested(session.End(batch)) == d.Id, "중단 전 획 요청");
        Expect(session.Chunk(d, 0, 10) == null, "중단 전 조각 응답");
      }
      using (var session = new Session(dir.FullName))
        Expect(session.Position == Wire(second), "중단 뒤 커서");
      Expect(Stored(dir.FullName, out var kept).SequenceEqual([b.Color, c.Color]) && kept == version,
        "중단 뒤 저장 내용");

      // 4. PC의 현재 커서와 다른 기준에서 시작한 묶음은 받지 않는다.
      using (var session = new Session(dir.FullName))
        Rejects(() => session.Begin(canvas, 5, third, reconcile: false, basis: first), "어긋난 기준 수락");

      // 5. 목록의 해시와 다른 본문은 저장하지 않는다.
      using (var session = new Session(dir.FullName))
      {
        var batch = session.Begin(canvas, 5, third, reconcile: false);
        session.Records(batch, d.Row(canvas));
        Expect(Requested(session.End(batch)) == d.Id, "해시 검사 전 획 요청");
        var tampered = (byte[])d.Body.Clone();
        tampered[^1] ^= 1;
        Rejects(() => session.Chunk(d, 0, tampered.Length, tampered), "해시가 다른 획 수락");
      }
      Expect(Stored(dir.FullName, out kept).SequenceEqual([b.Color, c.Color]) && kept == version,
        "거부 뒤 저장 내용");

      // 6. 다른 보관함으로 바뀌면 전체 목록을 대조한다. 같은 획은 다시 받지 않고 목록에 없는 획은 지운다.
      using (var session = new Session(dir.FullName))
      {
        var batch = session.Begin(canvas, 9, other, reconcile: true);
        session.Records(batch, c.Row(canvas), e.Row(canvas));
        Expect(Requested(session.End(batch)) == e.Id, "전체 대조에서 없는 획만 요청");
        Expect(Complete(session.Whole(e)), "전체 대조 완료");
      }
      using (var session = new Session(dir.FullName))
        Expect(session.Position == Wire(other), "전체 대조 뒤 커서");
      Expect(Stored(dir.FullName, out version).SequenceEqual([c.Color, e.Color]) && version.Revision == 9,
        "전체 대조 저장 내용");

      // 7. 제목만 바뀌면 획을 다시 받지 않는다. 페이지 버전은 그대로이고 다시 열어도 제목이 남는다.
      using (var session = new Session(dir.FullName))
      {
        var batch = session.Begin(canvas, 9, other, reconcile: false, titles: new() { [canvas] = "수업 필기" });
        Expect(Complete(session.End(batch)), "제목만 바뀐 묶음 완료");
      }
      using (var session = new Session(dir.FullName))
        Expect(session.Position == Wire(other), "제목 변경 뒤 커서");
      var renamed = PageLibrary.Read(dir.FullName)!;
      Expect(renamed.Titles?[canvas] == "수업 필기" && renamed.Pages.Single() == version, "제목 저장과 페이지 버전 유지");

      Console.WriteLine("획 보관함 첫 대조·변경분 이어받기·중단 롤백·기준 및 해시 거부·전체 대조·제목 변경 통과");
    }
    finally
    {
      SqliteConnection.ClearAllPools();
      dir.Delete(true);
    }
  }
}
