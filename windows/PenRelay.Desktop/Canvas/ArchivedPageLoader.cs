using System;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using PenRelay.Core;
using Windows.Graphics.Imaging;

namespace PenRelay.Desktop;

internal sealed record LoadedPage(string Path, byte[]? Png, CanvasImage Image, InkPage? Ink);

internal static class ArchivedPageLoader
{
  public static Task<LoadedPage> LoadAsync(string path, Guid? id, long revision,
      PageVersion? version, CanvasImage? current, CancellationToken token) => Task.Run(async () =>
  {
    if (version?.ArchiveKey != null)
    {
      var ink = PageLibrary.ReadStoredInk(Path.GetDirectoryName(path)!,version,token);
      var raster = InkDrawing.Rasterize(version,ink,token);
      return new LoadedPage(path,null,raster,ink);
    }
    var bytes = await File.ReadAllBytesAsync(path, token);
    CanvasImage image;
    if (version != null && current?.Document == version.Id && current.Revision == version.Revision &&
        current.Width == version.Width && current.Height == version.Height)
    {
      image = current;
    }
    else
    {
      using var stream = bytes.AsBufferStream();
      var decoder = await BitmapDecoder.CreateAsync(BitmapDecoder.PngDecoderId, stream);
      token.ThrowIfCancellationRequested();
      var pixels = await decoder.GetPixelDataAsync(BitmapPixelFormat.Rgba8, BitmapAlphaMode.Straight,
          new BitmapTransform(), ExifOrientationMode.IgnoreExifOrientation, ColorManagementMode.ColorManageToSRgb);
      image = new CanvasImage(id ?? Guid.Empty, revision, (int)decoder.PixelWidth,
          (int)decoder.PixelHeight, pixels.DetachPixelData(), "");
    }
    return new LoadedPage(path, bytes, image, null);
  }, token);
}
