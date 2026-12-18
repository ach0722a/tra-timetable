<#
  從 Windows 認證管理員讀出 TDX 金鑰（一般認證 "tdx/api"：使用者名稱 = Client Id，密碼 = Client Secret），
  寫入專案根目錄的 local.properties（TDX_CLIENT_ID / TDX_CLIENT_SECRET）。
  安全：本腳本不會輸出任何金鑰內容；local.properties 已列在 .gitignore。

  用法：powershell -ExecutionPolicy Bypass -File scripts\tdx-local-properties.ps1 [-Path <local.properties>]
#>
param(
    [string]$TdxTarget = "tdx/api",
    [string]$Path = (Join-Path (Split-Path -Parent $PSScriptRoot) "local.properties")
)
$ErrorActionPreference = "Stop"

Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class RailPalCred {
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct CREDENTIAL {
        public int Flags; public int Type; public string TargetName; public string Comment;
        public System.Runtime.InteropServices.ComTypes.FILETIME LastWritten;
        public int CredentialBlobSize; public IntPtr CredentialBlob; public int Persist;
        public int AttributeCount; public IntPtr Attributes; public string TargetAlias; public string UserName;
    }
    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredRead(string target, int type, int flags, out IntPtr cred);
    [DllImport("advapi32.dll")]
    private static extern void CredFree(IntPtr cred);
    public static string[] Read(string target) {
        IntPtr p;
        if (!CredRead(target, 1, 0, out p)) return null;
        try {
            var c = (CREDENTIAL)Marshal.PtrToStructure(p, typeof(CREDENTIAL));
            string secret = c.CredentialBlobSize > 0 ? Marshal.PtrToStringUni(c.CredentialBlob, c.CredentialBlobSize / 2) : "";
            return new string[] { c.UserName ?? "", secret };
        } finally { CredFree(p); }
    }
}
"@

function Escape-Prop([string]$v) { return $v.Replace('\', '\\').Replace(':', '\:').Replace('=', '\=') }

$values = [ordered]@{}
$tdx = [RailPalCred]::Read($TdxTarget)
if ($null -ne $tdx -and -not [string]::IsNullOrWhiteSpace($tdx[0]) -and -not [string]::IsNullOrWhiteSpace($tdx[1])) {
    $values["TDX_CLIENT_ID"] = $tdx[0].Trim()
    $values["TDX_CLIENT_SECRET"] = $tdx[1].Trim()
} else {
    Write-Warning "認證管理員找不到完整的 '$TdxTarget'，App 會使用示範資料。"
}
$tdx = $null

$lines = @()
if (Test-Path $Path) {
    $lines = @(Get-Content -LiteralPath $Path -Encoding UTF8 | Where-Object { $_ -notmatch '^\s*(TDX_CLIENT_ID|TDX_CLIENT_SECRET)\s*=' })
}
foreach ($k in $values.Keys) { $lines += ($k + "=" + (Escape-Prop $values[$k])) }
$utf8 = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllLines($Path, [string[]]$lines, $utf8)
Write-Output ("已寫入 " + (($values.Keys) -join ", ") + " 到 $Path（內容不顯示）。")
$values = $null
