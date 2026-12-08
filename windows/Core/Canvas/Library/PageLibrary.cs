using System.Text.Json;

namespace PenRelay.Core;

public sealed record PageVersion(Guid Id, long Revision, int Width = 1024, int Height = 640, string? ArchiveKey = null);
public sealed record CanvasGroup(Guid Id, Guid[] Canvases);
public sealed record PageCatalog(DateTimeOffset SyncedAt, PageVersion[] Pages, Dictionary<Guid,string>? Titles = null,
  CanvasGroup[]? Groups = null, Guid? Selected = null)
{
  public CanvasGroup[] PageGroups() => Groups ?? Pages.Select(p => new CanvasGroup(p.Id,[p.Id])).ToArray();
}
public sealed record LibraryUpdate(string Folder, PageCatalog? Catalog, bool Transferring, Guid? Selection = null);

// 한 세션의 전송을 순서대로 처리한다. 마지막 획까지 저장한 뒤에만 목록을 교체한다.
public sealed class PageLibrary(string folder, Action<LibraryUpdate> changed) : IDisposable
{
  private readonly StrokeArchive archive = new(folder);
  // 태블릿이 다음 묶음의 기준으로 삼을 현재 커서다.
  public object Position => archive.Position;
  public static InkPage ReadStoredInk(string directory, PageVersion page, CancellationToken token = default,
    bool forThumbnail = false) => StoredInkCache.Read(directory,page,forThumbnail,token);
  private PageVersion[]? proposed;
  private Dictionary<Guid,string>? titles;
  private CanvasGroup[]? groups;
  private Guid? selected;
  private long sequence = -1;
  private string? requested;
  public void RequestSelection(Guid id) => Interlocked.Exchange(ref requested,id.ToString());
  public string? TakeRequest() => groups == null ? null : Interlocked.Exchange(ref requested,null);
  private bool ReadSelection(JsonElement body)
  {
    if (!body.TryGetProperty("selected",out var value)) return false;
    long next = body.GetProperty("navSeq").GetInt64();
    if (next <= sequence) return false;
    sequence = next;
    selected = value.GetGuid();
    return true;
  }
  private Guid batch;
  private PageCatalog? catalog = Read(folder);
  // 파일이 아니라 화면이 페이지 버전을 구분하는 열쇠다. 버전이 바뀌면 ArchiveKey가 달라진다.
  public static string ImagePath(string directory, PageVersion page) =>
    Path.Combine(directory, $"{page.Id:N}-{page.Revision}-{page.ArchiveKey}.png");
  public static PageCatalog? Read(string directory) => StrokeArchive.ReadCatalog(directory);
  public CanvasReply? Accept(Frame item)
  {
    if (item.Kind == FrameKind.PageCurrent)
    {
      using var receipt = JsonDocument.Parse(item.Payload);
      if (receipt.RootElement.TryGetProperty("selected",out _))
      {
        if (ReadSelection(receipt.RootElement) && catalog?.Pages.Any(p => p.Id == selected) == true)
          changed(new(folder,catalog,proposed != null,selected));
        return null;
      }
      if (catalog == null || proposed != null || receipt.RootElement.GetProperty("batch").GetGuid() != batch)
        throw new InvalidDataException("일치하지 않는 페이지 목록 확인");
      changed(new(folder,catalog,false));
      return null;
    }
    if (item.Kind == FrameKind.PageChunk) return FinishStrokeBatch(archive.Chunk(item.Payload));
    using var json = JsonDocument.Parse(item.Payload);
    var root = json.RootElement;
    if (archive.Active) return FinishStrokeBatch(archive.Inventory(root));
    if (proposed != null) throw new InvalidDataException("페이지 목록 전송 중복");
    batch = root.GetProperty("batch").GetGuid();
    proposed = root.GetProperty("pages").EnumerateArray().Select(p => p.GetArrayLength() == 4
      ? new PageVersion(p[0].GetGuid(),p[1].GetInt64(),p[2].GetInt32(),p[3].GetInt32())
      : throw new InvalidDataException("페이지 목록 형식 오류")).ToArray();
    if (proposed.Any(p => p.Revision < 0 || p.Width is < 1 or > 2048 || p.Height is < 1 or > 2048) ||
      proposed.Select(p => p.Id).Distinct().Count() != proposed.Length)
      throw new InvalidDataException("페이지 목록 형식 오류");
    groups = root.GetProperty("groups").EnumerateArray().Select(row => new CanvasGroup(row.GetProperty("id").GetGuid(),
      row.GetProperty("canvases").EnumerateArray().Select(id => id.GetGuid()).ToArray())).ToArray();
    var members = groups.SelectMany(g => g.Canvases).ToArray();
    if (groups.Any(g => g.Canvases.Length == 0) || groups.Select(g => g.Id).Distinct().Count() != groups.Length ||
      members.Length != proposed.Length || !members.ToHashSet().SetEquals(proposed.Select(p => p.Id)))
      throw new InvalidDataException("캔버스 구성 오류");
    ReadSelection(root);
    titles = new();
    var ids = proposed.Select(p => p.Id).ToHashSet();
    foreach (var name in root.GetProperty("titles").EnumerateObject())
    {
      var title = name.Value.GetString();
      if (!Guid.TryParse(name.Name, out var id) || !ids.Contains(id) || string.IsNullOrWhiteSpace(title) ||
        title.Length > 80 || !titles.TryAdd(id,title)) throw new InvalidDataException("페이지 제목 형식 오류");
    }
    archive.Begin(batch,root,proposed);
    changed(new(folder,catalog,true));
    return null;
  }
  private CanvasReply? FinishStrokeBatch(CanvasReply? reply)
  {
    if (!archive.Ready) return reply;
    catalog = archive.Commit(new(DateTimeOffset.UtcNow,proposed!,titles,groups,selected),catalog);
    proposed = null;
    changed(new(folder,catalog,true,selected));
    return new(FrameKind.PageReply,JsonSerializer.SerializeToUtf8Bytes(new { batch, complete = true }));
  }

  public void Dispose() => archive.Dispose();
}
