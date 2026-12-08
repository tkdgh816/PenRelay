using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;

using PenRelay.Core;
using PenRelay.Host;

using Microsoft.Graphics.Canvas;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

using QRCoder;

namespace PenRelay.Desktop;

public sealed partial class HostWindow
{
  private void StopHost(object sender, RoutedEventArgs e)
  {
    Stop.IsEnabled = false;
    session?.Stop();
  }
  private void ClearInvitation()
  {
    expires = default;
    candidate = null;
    Pairing.Text = "";
    Approve.IsEnabled = false;
    SetQr(InviteQr, null);
    InviteQr.Visibility = Visibility.Collapsed;
  }
  private void ShowQr(string token)
  {
    var payload = JsonSerializer.Serialize(new
    {
      type = "penrelay-invite-1",
      pc = Environment.MachineName,
      route = SelectedRoute.ToString(),
      host = listeningAddress,
      port = session!.SessionPort,
      pairingPort = session.PairingPort,
      pin = hostFingerprint,
      token
    });
    SetQr(InviteQr, payload);
    InviteQr.Visibility = Visibility.Visible;
    InviteQr.StartBringIntoView();
  }
  private void SetQr(CanvasControl view, string? payload)
  {
    using var data = payload == null ? null : QRCodeGenerator.GenerateQrCode(payload, QRCodeGenerator.ECCLevel.M);
    if (view == DirectQr)
    {
      directQrMatrix = data?.ModuleMatrix.ToArray();
    }
    else
    {
      inviteQrMatrix = data?.ModuleMatrix.ToArray();
    }
    view.Invalidate();
  }
  private void DrawQr(CanvasControl view, CanvasDrawEventArgs args)
  {
    var matrix = view == DirectQr ? directQrMatrix : inviteQrMatrix;
    if (matrix == null)
    {
      return;
    }
    int width = (int)Math.Round(view.ActualWidth * view.Dpi / 96);
    int height = (int)Math.Round(view.ActualHeight * view.Dpi / 96);
    int step = Math.Min(width, height) / matrix.Length;
    int left = (width - matrix.Length * step) / 2;
    int top = (height - matrix.Length * step) / 2;
    var drawing = args.DrawingSession;
    drawing.Units = CanvasUnits.Pixels;
    drawing.Antialiasing = CanvasAntialiasing.Aliased;
    for (int y = 0; y < matrix.Length; y++)
    {
      for (int x = 0; x < matrix.Length; x++)
      {
        if (matrix[y][x])
        {
          drawing.FillRectangle(left + x * step, top + y * step, step, step, Microsoft.UI.Colors.Black);
        }
      }
    }
  }
  private void InviteDevice(object sender, RoutedEventArgs e) => session?.RequestInvitation();
  private void ApproveDevice(object sender, RoutedEventArgs e)
  {
    if (candidate != null)
    {
      session?.ApproveDevice(candidate);
    }

    ClearInvitation();
  }
  private void ListDevices()
  {
    DeviceError.Visibility = Visibility.Collapsed;
    var previous = Devices.SelectedItem as string;
    try
    {
      var pins = RegisteredDevices.RegisteredKeys();
      Devices.ItemsSource = pins;
      Devices.SelectedItem = pins.FirstOrDefault(pin => pin == previous) ?? pins.FirstOrDefault();
      Devices.PlaceholderText = "등록된 기기 없음";
    }
    catch (Exception ex)
    {
      Devices.ItemsSource = null;
      Devices.PlaceholderText = "등록 목록을 열 수 없습니다";
      ShowDeviceError(ex.Message);
    }
  }
  private void DeviceSelected(object sender, SelectionChangedEventArgs e)
  {
    if (Revoke == null) return;
    DeviceError.Visibility = Visibility.Collapsed;
    Revoke.IsEnabled = Devices.SelectedItem is string;
  }
  private void ShowDeviceError(string message)
  {
    DeviceError.Text = message;
    DeviceError.Visibility = Visibility.Visible;
  }
  private async void RevokeDevice(object sender, RoutedEventArgs e)
  {
    if (Devices.SelectedItem is not string key)
    {
      return;
    }

    var dialog = new ContentDialog
    {
      XamlRoot = Nav.XamlRoot,
      RequestedTheme = Shell.RequestedTheme,
      Title = "이 기기의 등록을 해제하시겠습니까?",
      Content = key,
      PrimaryButtonText = "등록 해제",
      CloseButtonText = "취소",
      DefaultButton = ContentDialogButton.Close
    };
    if (await dialog.ShowAsync() == ContentDialogResult.Primary)
    {
      try
      {
        RegisteredDevices.Revoke(key);
        ListDevices();
      }
      catch (Exception ex) { ShowDeviceError("등록 해제 실패 · " + ex.Message); }
    }
  }
}
