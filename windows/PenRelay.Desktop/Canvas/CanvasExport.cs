using System;
using System.Collections.Generic;
using System.IO;
using System.Threading.Tasks;
using Microsoft.UI.Xaml;
using PenRelay.Core;
using Windows.Graphics.Imaging;
using Windows.Storage.Pickers;
using Windows.Storage.Streams;

namespace PenRelay.Desktop;

internal static class CanvasExport
{
  // 종이의 흰 배경까지 합성해서 앱에 표시된 색으로 보관한다.
  internal static async Task<byte[]> EncodePngAsync(CanvasImage image)
  {
    var rgba = (byte[])image.Rgba.Clone();
    for (int p = 0; p < rgba.Length; p += 4)
    {
      int alpha = rgba[p + 3];
      for (int c = 0; c < 3; c++)
      {
        rgba[p + c] = (byte)((rgba[p + c] * alpha + 255 * (255 - alpha) + 127) / 255);
      }

      rgba[p + 3] = 255;
    }
    using var stream = new InMemoryRandomAccessStream();
    var encoder = await BitmapEncoder.CreateAsync(BitmapEncoder.PngEncoderId, stream);
    encoder.SetPixelData(BitmapPixelFormat.Rgba8, BitmapAlphaMode.Ignore, (uint)image.Width,
        (uint)image.Height, 96, 96, rgba);
    await encoder.FlushAsync();
    stream.Seek(0);
    using var read = stream.AsStreamForRead();
    using var bytes = new MemoryStream();
    await read.CopyToAsync(bytes);
    return bytes.ToArray();
  }
  internal static async Task<string?> SaveAsync(Window owner, string format, Func<Stream, Task> write)
  {
    var picker = new FileSavePicker { SuggestedFileName = $"펜 릴레이 {DateTime.Now:yyyyMMdd-HHmmss}" };
    picker.FileTypeChoices.Add(format + " 이미지", new List<string> { "." + format.ToLowerInvariant() });
    WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(owner));
    var file = await picker.PickSaveFileAsync();
    if (file == null)
    {
      return null;
    }

    using var tx = await file.OpenTransactedWriteAsync();
    tx.Stream.Size = 0;
    using (var output = tx.Stream.AsStreamForWrite())
    {
      await write(output);
      await output.FlushAsync();
      await tx.CommitAsync();
    }
    return file.Name;
  }
}
