using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using Microsoft.Win32;

namespace PenRelay.Desktop;

public sealed record HostAddress(string Ip, string Adapter)
{
  public override string ToString() => $"{Ip} · {Adapter}";
}
internal static class HostAddresses
{
  public static List<HostAddress> List(ConnectionRoute route)
  {
    if (route == ConnectionRoute.Reverse)
    {
      return [new("127.0.0.1", "USB 루프백")];
    }

    var items = from nic in NetworkInterface.GetAllNetworkInterfaces()
                where nic.OperationalStatus == OperationalStatus.Up && nic.NetworkInterfaceType != NetworkInterfaceType.Loopback
                from addr in nic.GetIPProperties().UnicastAddresses
                where addr.Address.AddressFamily == AddressFamily.InterNetwork
                let usb = IsUsb(nic)
                where route != ConnectionRoute.Tether || usb
                orderby nic.GetIPProperties().GatewayAddresses.Count > 0 descending
                select new HostAddress(addr.Address.ToString(), nic.Name + " · " + nic.Description);
    return items.ToList();
  }

  private static bool IsUsb(NetworkInterface adapter)
  {
    const string networkClass = @"SYSTEM\CurrentControlSet\Control\Network\{4D36E972-E325-11CE-BFC1-08002BE10318}";
    using var connection = Registry.LocalMachine.OpenSubKey($@"{networkClass}\{adapter.Id}\Connection");
    if (connection?.GetValue("PnpInstanceID") is string device && device.StartsWith(@"USB\", StringComparison.OrdinalIgnoreCase))
    {
      return true;
    }

    return new[] { "Remote NDIS", "RNDIS", "USB", "NCM" }.Any(word =>
            adapter.Description.Contains(word, StringComparison.OrdinalIgnoreCase));
  }
}
