using System;
using System.IO;
using System.Text.Json;
using System.Threading.Tasks;
using PenRelay.Core;

namespace PenRelay.Desktop;

public sealed partial class HostWindow
{
  private void ChooseCanvas(Guid id)
  {
    Workspace.Choose(id);
    navigationSession?.RequestSelection(id);
  }
  private void MirrorCanvas()
  {
    if (overlay == null || !CanShow(overlay))
    {
      return;
    }

    overlay.Show(Workspace.LibrarySnapshot, Workspace.CurrentId);
    Workspace.Mirror(overlay.Viewer);
  }
  private static string LibraryFolder(string pin)
  {
    try
    {
      return Path.Combine(Windows.Storage.ApplicationData.Current.LocalFolder.Path, "StrokeLibrary", pin);
    }
    catch (Exception ex) when (ex is InvalidOperationException or System.Runtime.InteropServices.COMException)
    {
      throw new IOException("보관함을 열려면 설치된 펜 릴레이 패키지를 실행하세요.", ex);
    }
  }
  private int libraryGeneration;
  private async Task ShowLibrary(string pin)
  {
    int generation = ++libraryGeneration;
    string folder;
    PageCatalog? catalog;
    try
    {
      folder = LibraryFolder(pin);
      if (lastCatalog != null && Workspace.LibrarySnapshot?.Folder == folder)
      {
        return;
      }

      lastCatalog = null;
      Workspace.SetLibrary(new(folder, null, false));
      MirrorCanvas();
      catalog = await Task.Run(() => PageLibrary.Read(folder));
    }
    catch (Exception ex) when (ex is JsonException or IOException or UnauthorizedAccessException or
      Microsoft.Data.Sqlite.SqliteException or System.Runtime.InteropServices.COMException or System.ComponentModel.Win32Exception)
    {
      if (generation == libraryGeneration)
      {
        Error("페이지 보관함을 읽을 수 없습니다. " + ex.Message);
      }

      return;
    }
    if (generation != libraryGeneration)
    {
      return;
    }

    lastCatalog = catalog;
    Workspace.SetLibrary(new(folder, lastCatalog, false));
    if (catalog?.Selected is Guid initial)
    {
      Workspace.Choose(initial);
    }

    MirrorCanvas();
    SetSyncState(Model.PeerOnline ? "연결됨" : "오프라인");
  }
  private void SetSyncState(string state) => Model.Document = state + (lastCatalog == null ?
        " · 동기화한 페이지 없음" : $" · 마지막 동기화 {lastCatalog.SyncedAt.ToLocalTime():yyyy.MM.dd HH:mm:ss}");

  private void ShowSyncedLibrary(LibraryUpdate update)
  {
    libraryGeneration++;
    lastCatalog = update.Catalog;
    Workspace.SetLibrary(update);
    if (update.Selection is Guid id)
    {
      Workspace.Choose(id);
    }

    MirrorCanvas();
    SetSyncState(update.Transferring ? "동기화 중" : "동기화 완료");
  }
}
