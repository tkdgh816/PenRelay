using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.NetworkInformation;
using System.Net.Sockets;

using PenRelay.Host;


namespace PenRelay.Desktop;

public sealed class DigitizerViewModel
{
  public List<PenMonitor> Monitors { get; } = PenMonitor.List();
  public string[] Addresses { get; } = NetworkInterface.GetAllNetworkInterfaces()
      .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
      .SelectMany(n => n.GetIPProperties().UnicastAddresses)
      .Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork)
      .Select(a => a.Address.ToString()).Append("127.0.0.1").Distinct().ToArray();

}
