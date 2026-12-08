using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace PenRelay.Host;

[System.Runtime.Versioning.SupportedOSPlatform("windows")]
public static class HostIdentity
{
  // 현재 사용자의 내보낼 수 없는 키를 열거나 만들고, 그 키로 서버 인증서를 새로 발급한다.
  public static X509Certificate2 Open(string name = "PenRelay.Host.v1")
  {
    var provider = CngProvider.MicrosoftSoftwareKeyStorageProvider;
    using var key = CngKey.Exists(name, provider) ? CngKey.Open(name, provider) :
      CngKey.Create(CngAlgorithm.ECDsaP256, name, new CngKeyCreationParameters
      { Provider = provider, ExportPolicy = CngExportPolicies.None, KeyUsage = CngKeyUsages.Signing });
    using var signing = new ECDsaCng(key);
    var request = new CertificateRequest("CN=Pen Relay", signing, HashAlgorithmName.SHA256);
    return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddYears(1));
  }
}
