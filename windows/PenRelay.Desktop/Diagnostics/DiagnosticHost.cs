using System;
using System.IO;
using System.Net;
using System.Threading;
using System.Threading.Tasks;
using System.Security.Cryptography;
using PenRelay.Core;
using PenRelay.Host;

namespace PenRelay.Diagnostics;

[System.Runtime.Versioning.SupportedOSPlatform("windows")]
internal static class DiagnosticHost
{
  private static HostCommand? ParseCommand(string? line)
  {
    if (line == null || line == "stop") return null;
    return line.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries) switch
    {
      ["invite"] => new(HostCommandKind.Invite),
      ["approve", var key] => new(HostCommandKind.Approve, key),
      ["cancel"] => new(HostCommandKind.Cancel),
      ["list"] => new(HostCommandKind.List),
      ["disconnect"] => new(HostCommandKind.Disconnect),
      ["pause"] => new(HostCommandKind.Pause),
      ["resume"] => new(HostCommandKind.Resume),
      ["revoke", var key] => new(HostCommandKind.Revoke, key),
      _ => new(HostCommandKind.Unknown)
    };
  }
  public static async Task Run(IPAddress address, int sessionPort, int pairPort, bool temporary, PenMonitor? target = null, CanvasReplica? replica = null, Func<Task<string?>>? read = null, Action<HostEvent>? report = null, bool slowCanvas = true)
  {
    if (address.Equals(IPAddress.Any) || address.Equals(IPAddress.IPv6Any))
      throw new ArgumentException("대기할 PC의 개별 LAN 주소를 지정하세요.");
    var directory = temporary ? Directory.CreateTempSubdirectory("penrelay-lan-").FullName :
      SessionListener.TrustDirectory;
    string keyName = temporary ? "PenRelay.Test." + Guid.NewGuid().ToString("N") : "PenRelay.Host.v1";
    try
    {
      using var identity = SessionListener.OpenHostIdentity(keyName);
      if (temporary)
      {
        using var reopened = SessionListener.OpenHostIdentity(keyName);
        if (TrustedConnections.Fingerprint(identity) != TrustedConnections.Fingerprint(reopened))
          throw new InvalidOperationException("저장된 PC 키 지문 불일치");
      }
      using var trust = new DeviceTrust(directory);
      report ??= e => Console.WriteLine(e.Message);
      read ??= Console.In.ReadLineAsync;
      void SlowCanvasReader(Frame frame)
      {
        if (frame.Kind == FrameKind.CommitBegin)
        {
          using var json = System.Text.Json.JsonDocument.Parse(frame.Payload);
          var b = json.RootElement;
          report(new(HostEventKind.Notice, $"전송 {b.GetProperty("newRev").GetString()} {b.GetProperty("full").GetBoolean()} {b.GetProperty("byteLength").GetInt32()}"));
        }
        if (frame.Kind != FrameKind.Chunk) return;
        if (System.Buffers.Binary.BinaryPrimitives.ReadInt32BigEndian(frame.Payload.AsSpan(16)) == 0) report(new(HostEventKind.Notice, "첫조각"));
        Thread.Sleep(20);
      }

      await SessionListener.Serve(trust, address, sessionPort, pairPort, identity, target, replica,
          async () => ParseCommand(await read()), report, afterCanvasFrame: temporary && slowCanvas ? SlowCanvasReader : null);
    }
    finally
    {
      if (temporary)
      {
        if (CngKey.Exists(keyName))
        {
          using var key = CngKey.Open(keyName);
          key.Delete();
        }
        File.Delete(Path.Combine(directory, "trusted-keys.txt"));
        File.Delete(Path.Combine(directory, "owner.lock"));
        Directory.Delete(directory);
      }
    }
  }

}
