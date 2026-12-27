$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$managerType=[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]
$propertiesType=[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties,Windows.Media.Control,ContentType=WindowsRuntime]
$streamType=[Windows.Storage.Streams.IRandomAccessStreamWithContentType,Windows.Storage.Streams,ContentType=WindowsRuntime]
$null=[Windows.Storage.Streams.IRandomAccessStream,Windows.Storage.Streams,ContentType=WindowsRuntime]
$null=[Windows.Storage.Streams.IInputStream,Windows.Storage.Streams,ContentType=WindowsRuntime]
$readerType=[Windows.Storage.Streams.DataReader,Windows.Storage.Streams,ContentType=WindowsRuntime]
$asTask=[System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.IsGenericMethod -and $_.GetParameters().Length -eq 1 -and $_.GetGenericArguments().Length -eq 1 } | Select-Object -First 1
function Wait-MediaResult($operation,$type) {
    $task=$asTask.MakeGenericMethod($type).Invoke($null,@($operation))
    if (!$task.Wait(4000)) { throw 'Media request timed out' }
    $task.Result
}
$manager=Wait-MediaResult ($managerType::RequestAsync()) $managerType

function Get-Cover($media) {
    $a=Wait-MediaResult ($media.Thumbnail.OpenReadAsync()) $streamType
    $iface=[Windows.Storage.Streams.IRandomAccessStream]
    $size=$iface.GetProperty('Size').GetValue($a)
    if (!$size -or $size -gt 4194304) { throw 'Invalid artwork size' }
    $inputStream=$iface.GetMethod('GetInputStreamAt').Invoke($a,@([uint64]0))
    $reader=$readerType::new($inputStream)
    try {
        $count=Wait-MediaResult ($reader.LoadAsync($size)) ([uint32])
        $bytes=[byte[]]::new($count)
        $reader.ReadBytes($bytes)
        [Convert]::ToBase64String($bytes)
    } finally { $reader.Dispose() }
}

function Encode-Text([string]$text) {
    [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($text))
}

$lastCover=''
while ($null -ne ($request=[Console]::ReadLine())) {
    $line=''
    try {
        foreach ($session in $manager.GetSessions()) {
            if ($session.SourceAppUserModelId -notmatch '^(Spotify(\.exe)?|SpotifyAB\.SpotifyMusic_.+!Spotify)$') { continue }
            $status=$session.GetPlaybackInfo().PlaybackStatus.ToString()
            if ($status -eq 'Paused') { $line='paused'; continue }
            if ($status -ne 'Playing') { continue }
            $media=Wait-MediaResult ($session.TryGetMediaPropertiesAsync()) $propertiesType
            if (!$media.Title) { continue }
            $key=(Encode-Text $media.Title)+':'+(Encode-Text $media.Artist)+':'+(Encode-Text $media.AlbumTitle)
            $cover=''
            if ($request -eq 'cover' -and $media.Thumbnail) {
                if ($lastCover -eq $key) { $cover='=' }
                else {
                    try { $cover=Get-Cover $media; $lastCover=$key } catch { $lastCover='' }
                }
            } else { $lastCover='' }
            $position=0
            $duration=0
            try {
                $timeline=$session.GetTimelineProperties()
                $position=[long]($timeline.Position-$timeline.StartTime).TotalMilliseconds
                $duration=[long]($timeline.EndTime-$timeline.StartTime).TotalMilliseconds
                $elapsed=([DateTimeOffset]::UtcNow-$timeline.LastUpdatedTime).TotalMilliseconds
                if ($elapsed -ge 0 -and $elapsed -lt $duration) { $position+=[long]$elapsed }
            } catch { $duration=0 }
            $line=$key+':'+$cover+':'+$position+':'+$duration
            break
        }
    } catch { $line='' }
    if (!$line -or $line -eq 'paused') { $lastCover='' }
    [Console]::WriteLine($line)
}
