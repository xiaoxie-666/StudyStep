param(
    [Parameter(Mandatory=$true)][string]$JMeter,
    [ValidateRange(1,10000)][int]$Threads = 1000,
    [ValidateRange(1,1000000)][int]$Stock = 100,
    [ValidateRange(1,9000)][int]$AccountStart = 1001,
    [ValidateRange(1,1800)][int]$RampSeconds = 30,
    [ValidateRange(1,65535)][int]$Port = 8080,
    [ValidateRange(1,3600)][int]$WaitSeconds = 180,
    [string]$AdminUser = 'admin',
    [string]$AdminPassword = 'Admin@123',
    [string]$StudentPassword = 'Loadtest@123'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
if ($AccountStart + $Threads - 1 -gt 10000) { throw 'Account range exceeds the provisioned limit of loadtest10000.' }
if (-not (Test-Path -LiteralPath $JMeter -PathType Leaf)) { throw 'Pass the full path to jmeter.bat.' }
$jmeterPath = (Resolve-Path -LiteralPath $JMeter).Path
$origin = "http://127.0.0.1:$Port/api"
function Invoke-StudyApi($Method, $Path, $Body, $Token) {
    $request = @{ Method=$Method; Uri="$origin$Path"; ContentType='application/json'; TimeoutSec=30 }
    if ($null -ne $Body) { $request.Body = $Body | ConvertTo-Json -Compress }
    if ($Token) { $request.Headers = @{ Authorization = "Bearer $Token" } }
    $response = Invoke-RestMethod @request
    if ($response.code -ne 0) { throw "StudyStep API error $($response.code) for $Path" }
    $response.data
}
function LocalTime($OffsetMinutes) {
    [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTimeOffset]::UtcNow.AddMinutes($OffsetMinutes), 'China Standard Time').ToString('yyyy-MM-ddTHH:mm:ss')
}
function Read-Counts($ActivityId) {
    $query = @"
SELECT a.stock_total,a.stock_left,
 (SELECT COUNT(*) FROM coupon_claim c WHERE c.activity_id=a.id AND c.status='PENDING'),
 (SELECT COUNT(*) FROM coupon_claim c WHERE c.activity_id=a.id AND c.status='ISSUED'),
 (SELECT COUNT(*) FROM user_coupon u JOIN coupon_claim c ON u.claim_id=c.id WHERE c.activity_id=a.id),
 (SELECT COUNT(DISTINCT c.user_id) FROM coupon_claim c WHERE c.activity_id=a.id),
 (SELECT COUNT(*) FROM coupon_outbox o JOIN coupon_claim c ON o.claim_id=c.id WHERE c.activity_id=a.id AND o.state='SENT')
FROM coupon_activity a WHERE a.id=$ActivityId
"@
    $row = & docker compose exec -T mysql env MYSQL_PWD=course-local-only mysql -ustudystep_course -N -B studystep_course -e $query
    if ($LASTEXITCODE -ne 0 -or -not $row) { throw 'MySQL coupon verification failed.' }
    @($row.Trim() -split '\s+' | ForEach-Object { [int]$_ })
}
Push-Location $repo
try {
    $admin = Invoke-StudyApi POST '/auth/login' @{username=$AdminUser;password=$AdminPassword} $null
    $null = Invoke-StudyApi POST '/auth/login' @{username="loadtest$AccountStart";password=$StudentPassword} $null
    $null = Invoke-StudyApi POST '/auth/login' @{username="loadtest$($AccountStart+$Threads-1)";password=$StudentPassword} $null
    $activity = Invoke-StudyApi POST '/admin/learning/activities' @{
        courseId=1; title="JMeter $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss.fff')"; stock=$Stock
        startsAt=(LocalTime -1); endsAt=(LocalTime 60); redeemBy=(LocalTime 1440)
    } $admin.token
    $run = Join-Path $PSScriptRoot "results/coupon-$($activity.id)-$(Get-Date -Format 'yyyyMMdd-HHmmss')"
    New-Item -ItemType Directory -Path $run -Force | Out-Null
    $csv = Join-Path $run 'users.csv'
    0..($Threads-1) | ForEach-Object { "loadtest$($AccountStart+$_),$StudentPassword" } | Set-Content -LiteralPath $csv -Encoding ascii
    "ActivityId=$($activity.id)`nThreads=$Threads`nStock=$Stock`nRampSeconds=$RampSeconds`nAccountStart=$AccountStart`nPort=$Port" |
        Set-Content -LiteralPath (Join-Path $run 'run-info.txt') -Encoding utf8
    $jtl = Join-Path $run 'requests.jtl'
    & $jmeterPath -n -t (Join-Path $PSScriptRoot 'coupon-burst.jmx') -l $jtl -j (Join-Path $run 'jmeter.log') -e -o (Join-Path $run 'report') "`"-Jusers=$csv`"" "-Jactivity=$($activity.id)" "-Jthreads=$Threads" "-Jramp=$RampSeconds" "-Jport=$Port" '-Jjmeter.save.saveservice.output_format=csv'
    $jmeterExit = $LASTEXITCODE
    $samples = @(Import-Csv -LiteralPath $jtl)
    $claims = @($samples | Where-Object { $_.label -like 'Coupon claim*' })
    $accepted = @($claims | Where-Object { $_.responseCode -in @('200','202') }).Count
    $rejected = @($claims | Where-Object { $_.responseCode -eq '409' }).Count
    $limited = @($claims | Where-Object { $_.responseCode -eq '429' }).Count
    $errors = @($samples | Where-Object { $_.success -ne 'true' }).Count
    $deadline = (Get-Date).AddSeconds($WaitSeconds)
    do {
        $counts = Read-Counts $activity.id
        if ($counts[2] -eq 0 -and $counts[6] -eq $counts[3] -and $counts[3] -eq $accepted) { break }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    $expected = [Math]::Min($Threads-$limited, $Stock)
    $valid = $jmeterExit -eq 0 -and $claims.Count -eq $Threads -and $errors -eq 0 -and $accepted -eq $expected -and
      $counts.Count -eq 7 -and $counts[0] -eq $Stock -and $counts[0] -eq ($counts[1] + $counts[2] + $counts[3]) -and
      $counts[2] -eq 0 -and $counts[3] -eq $accepted -and $counts[3] -eq $counts[4] -and
      $counts[4] -eq $counts[5] -and $counts[5] -eq $counts[6]
    @("ActivityId=$($activity.id)", "ClaimSamples=$($claims.Count)", "Accepted=$accepted", "Rejected=$rejected", "Limited=$limited",
      "UnexpectedErrors=$errors", "Total=$($counts[0])", "Remaining=$($counts[1])", "Pending=$($counts[2])", "Issued=$($counts[3])",
      "Coupons=$($counts[4])", "DistinctUsers=$($counts[5])", "OutboxSent=$($counts[6])", "Passed=$valid") |
        Tee-Object -FilePath (Join-Path $run 'acceptance.txt')
    Write-Host "Report: $run"
    if (-not $valid) { throw 'Coupon JMeter acceptance failed. Review requests.jtl, acceptance.txt, and service logs.' }
} finally {
    Pop-Location
}
