<#
  從 TDX 抓一次公開資料，打包進 APK（app/src/main/assets/tdx/）。抓到的都是公開資料，不含金鑰，可以 commit。
  - stations.json        車站（站碼、中英文名、座標）+ 所屬路線（StationOfLine + Line）
  - general_timetable.json 定期時刻表（GeneralTrainTimetable，壓縮成 App 自己的精簡格式）
  - fares.json           全線票價表（ODFare 一次回傳全部約 100 萬筆，gzip 約 17 MB、解壓約 660 MB；
                         不支援 $top/$skip/$filter，不需分頁；精簡成每組起訖站三種車種約 1 MB）

  金鑰：從 Windows 認證管理員一般認證 "tdx/api" 讀取（使用者名稱 = Client Id，密碼 = Client Secret）。
  安全：不輸出金鑰或 token；錯誤只顯示 HTTP 狀態碼。

  配額：TDX 一般會員每分鐘 5 次，而且開發機、模擬器、手機共用同一把金鑰。本腳本總共 5 次呼叫，
  每次間隔 15 秒，遇到 429 等 30 秒重試（最多 4 次）。執行前請先關掉模擬器上的 App。

  用法：powershell -ExecutionPolicy Bypass -File scripts\fetch-tdx-assets.ps1
  之後執行：python scripts\compact-tdx-assets.py <暫存資料夾>（本腳本最後會自動呼叫）
#>
param(
    [string]$TdxTarget = "tdx/api",
    [int]$SpacingSeconds = 15
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class RailPalCred2 {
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

[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$cred = [RailPalCred2]::Read($TdxTarget)
if ($null -eq $cred -or [string]::IsNullOrWhiteSpace($cred[0]) -or [string]::IsNullOrWhiteSpace($cred[1])) {
    throw "認證管理員找不到完整的 '$TdxTarget'"
}
$tokenResp = Invoke-RestMethod -Method Post -Uri "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token" `
    -ContentType "application/x-www-form-urlencoded" `
    -Body @{ grant_type = "client_credentials"; client_id = $cred[0].Trim(); client_secret = $cred[1].Trim() }
$cred = $null
$headers = @{ Authorization = "Bearer " + $tokenResp.access_token; "Accept-Encoding" = "gzip" }
$tokenResp = $null

$tmp = Join-Path ([IO.Path]::GetTempPath()) ("tdx-assets-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tmp | Out-Null
$base = "https://tdx.transportdata.tw/api/basic/v3/Rail/TRA/"
$script:first = $true

function Get-Tdx([string]$path, [string]$outName) {
    if (-not $script:first) { Start-Sleep -Seconds $SpacingSeconds }
    $script:first = $false
    for ($i = 1; $i -le 4; $i++) {
        try {
            Invoke-WebRequest -UseBasicParsing -Uri ($base + $path) -Headers $headers -OutFile (Join-Path $tmp $outName) | Out-Null
            Write-Output ("OK  " + $outName)
            return
        } catch {
            $code = 0
            if ($_.Exception.Response) { $code = [int]$_.Exception.Response.StatusCode }
            if ($code -eq 429 -and $i -lt 4) { Write-Output "429，30 秒後重試 $outName"; Start-Sleep -Seconds 30; continue }
            throw ("TDX 呼叫失敗：$outName（HTTP $code）")
        }
    }
}

Get-Tdx 'Station?$format=JSON' "Station.json"
Get-Tdx 'StationOfLine?$format=JSON' "StationOfLine.json"
Get-Tdx 'Line?$format=JSON' "Line.json"
Get-Tdx 'GeneralTrainTimetable?$format=JSON' "GeneralTrainTimetable.json"
Get-Tdx 'ODFare?$format=JSON' "ODFare.json"
$headers = $null

python (Join-Path $PSScriptRoot "compact-tdx-assets.py") $tmp (Join-Path $root "app\src\main\assets\tdx")
if ($LASTEXITCODE -ne 0) { throw "compact-tdx-assets.py 失敗（原始資料留在 $tmp）" }
Remove-Item -Recurse -Force $tmp
