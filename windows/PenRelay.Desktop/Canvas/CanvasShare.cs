using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using Microsoft.UI.Xaml;
using Windows.ApplicationModel.DataTransfer;
using Windows.Storage;
using Windows.Storage.Streams;

namespace PenRelay.Desktop;

internal sealed class CanvasShare
{
  private readonly Window owner;
  private DataTransferManager? manager;
  private RandomAccessStreamReference? bitmap;
  private StorageFile? file;
  private bool closed;

  internal CanvasShare(Window owner)
  {
    this.owner = owner;
    owner.Closed += (_, _) =>
    {
      closed = true;
      if (manager != null) manager.DataRequested -= ShareRequested;
    };
  }
  [ComImport, Guid("3A3DCD6C-3EAB-43DC-BCDE-45671CE800C8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
  private interface IDataTransferManagerInterop
  {
    IntPtr GetForWindow(IntPtr hwnd, in Guid iid);
    void ShowShareUIForWindow(IntPtr hwnd);
  }
  internal async Task Show(byte[] bytes)
  {
    if (closed) return;
    var hwnd = WinRT.Interop.WindowNative.GetWindowHandle(owner);
    var interop = DataTransferManager.As<IDataTransferManagerInterop>();
    if (manager == null)
    {
      var iid = new Guid("A5CAEE9B-8708-49D1-8D36-67D25A8DA00C");
      var abi = interop.GetForWindow(hwnd, iid);
      try
      {
        manager = WinRT.MarshalInterface<DataTransferManager>.FromAbi(abi);
      }
      finally
      {
        Marshal.Release(abi);
      }
      manager.DataRequested += ShareRequested;
    }
    var nextBitmap = RandomAccessStreamReference.CreateFromStream(bytes.AsBufferStream());
    var nextFile = await StorageFile.CreateStreamedFileAsync("펜 릴레이.png", async request =>
      {
        try
        {
          using var output = request.AsStreamForWrite();
          await output.WriteAsync(bytes);
          await output.FlushAsync();
        }
        catch
        {
          request.FailAndClose(StreamedFileFailureMode.Failed);
        }
      }, nextBitmap);
    if (closed) return;
    bitmap = nextBitmap;
    file = nextFile;
    interop.ShowShareUIForWindow(hwnd);
  }
  private void ShareRequested(DataTransferManager sender, DataRequestedEventArgs args)
  {
    args.Request.Data.Properties.Title = "펜 릴레이 페이지";
    args.Request.Data.SetBitmap(bitmap!);
    args.Request.Data.SetStorageItems(new[] { file! });
  }
}

internal static class PageStream
{
  public static IRandomAccessStream AsBufferStream(this byte[] bytes) => new MemoryStream(bytes, false).AsRandomAccessStream();
}
