param([ValidateSet('java','mongo','kafka','hadoop','cloudflared')][string[]]$Components = @('java','mongo','kafka','hadoop'))
$ErrorActionPreference='Stop'
$scholarRoot=Split-Path -Parent $PSScriptRoot
$scholarCheckoutRuntime = Join-Path $scholarRoot '.runtime'
$scholarRuntime = if ($env:SM_LAUNCHER_STATE) { $env:SM_LAUNCHER_STATE } else { $scholarCheckoutRuntime }
$scholarDownloads=Join-Path $scholarRuntime 'downloads'
New-Item -ItemType Directory -Force -Path $scholarDownloads|Out-Null
function Get-ScholarArchive([string]$Url,[string]$File,[string]$Digest,[string]$Algorithm='SHA256'){
    if(-not(Test-Path -LiteralPath $File)){
        Invoke-WebRequest $Url -OutFile "$File.partial"
        Move-Item -LiteralPath "$File.partial" -Destination $File -Force
    }
    if((Get-FileHash -LiteralPath $File -Algorithm $Algorithm).Hash -ne $Digest){throw "Checksum mismatch: $File. Remove the incomplete archive and retry."}
}
function Expand-ScholarZip([string]$File){
    $scholarPrefix=[IO.Path]::GetFullPath($scholarRuntime).TrimEnd('\')+'\'
    $scholarZip=[IO.Compression.ZipFile]::OpenRead($File)
    try{
        foreach($scholarEntry in $scholarZip.Entries){
            if(-not ([IO.Path]::GetFullPath((Join-Path $scholarRuntime $scholarEntry.FullName))).StartsWith($scholarPrefix,[StringComparison]::OrdinalIgnoreCase)){throw 'Unsafe archive entry.'}
        }
    }finally{$scholarZip.Dispose()}
    Expand-Archive -LiteralPath $File -DestinationPath $scholarRuntime -Force
}
function Install-ScholarMongo([string]$File) {
    $scholarZip = [IO.Compression.ZipFile]::OpenRead($File)
    try {
        $scholarServers = @($scholarZip.Entries | Where-Object {
            $_.FullName -cmatch '^mongodb-win32-x86_64-windows-8\.0\.[0-9]+/bin/mongod\.exe$'
        })
        if ($scholarServers.Count -ne 1) { throw 'Unexpected official MongoDB archive layout.' }

        $scholarDirectory = $scholarServers[0].FullName.Split('/')[0]
        $scholarInstallRoot = (Get-Item -LiteralPath $scholarRuntime).FullName
        $scholarDestination = [IO.Path]::GetFullPath((Join-Path $scholarInstallRoot $scholarDirectory))
        $scholarStaging = [IO.Path]::GetFullPath((Join-Path $scholarInstallRoot ('.mongo-setup-' + [guid]::NewGuid().ToString('N'))))
        if ([IO.Path]::GetDirectoryName($scholarDestination) -ne $scholarInstallRoot -or
            [IO.Path]::GetDirectoryName($scholarStaging) -ne $scholarInstallRoot) {
            throw 'Unexpected MongoDB install path.'
        }
        $scholarFiles = @('bin/mongod.exe', 'LICENSE-Community.txt', 'MPL-2', 'THIRD-PARTY-NOTICES', 'README')
        $scholarEntries = foreach ($scholarFile in $scholarFiles) {
            $scholarMatches = @($scholarZip.Entries | Where-Object {
                $_.FullName -ceq "$scholarDirectory/$scholarFile" -and $_.Length -gt 0
            })
            if ($scholarMatches.Count -ne 1) { throw "Unexpected MongoDB archive entry: $scholarFile." }
            $scholarMatches[0]
        }

        [IO.Directory]::CreateDirectory((Join-Path $scholarStaging 'bin')) | Out-Null
        try {
            foreach ($scholarEntry in $scholarEntries) {
                $scholarRelative = $scholarEntry.FullName.Substring($scholarDirectory.Length + 1)
                [IO.Compression.ZipFileExtensions]::ExtractToFile($scholarEntry, (Join-Path $scholarStaging $scholarRelative))
            }
            [IO.Directory]::Move($scholarStaging, $scholarDestination)
        } finally {
            if (Test-Path -LiteralPath $scholarStaging) {
                foreach ($scholarFile in $scholarFiles) {
                    Remove-Item -LiteralPath (Join-Path $scholarStaging $scholarFile) -ErrorAction SilentlyContinue
                }
                Remove-Item -LiteralPath (Join-Path $scholarStaging 'bin') -ErrorAction SilentlyContinue
                Remove-Item -LiteralPath $scholarStaging -ErrorAction SilentlyContinue
            }
        }
    } finally {
        $scholarZip.Dispose()
    }
}
foreach($scholarComponent in $Components){
    switch($scholarComponent){
        java {
            $scholarHomeFile=Join-Path $scholarRuntime 'java-home.txt'
            $scholarCheckoutHome = Join-Path $scholarCheckoutRuntime 'java-home.txt'
            if((Test-Path -LiteralPath $scholarHomeFile) -and (Test-Path -LiteralPath (Join-Path ((Get-Content -LiteralPath $scholarHomeFile -Raw).Trim()) 'bin\javac.exe'))){
                if ($scholarCheckoutHome -ne $scholarHomeFile) { Copy-Item -LiteralPath $scholarHomeFile -Destination $scholarCheckoutHome }
                Write-Output 'Java already available.'
                continue
            }
            $scholarRelease=Invoke-RestMethod 'https://api.github.com/repos/adoptium/temurin21-binaries/releases/latest' -Headers @{'User-Agent'='ScholarshipMapCourseProject'}
            $scholarAsset=$scholarRelease.assets|Where-Object {$_.name -like 'OpenJDK21U-jdk_x64_windows_hotspot_*.zip'}|Select-Object -First 1
            if(-not $scholarAsset){throw 'Official Java21 Windows JDK not found.'}
            $scholarDigest=$scholarAsset.digest -replace '^sha256:',''
            if($scholarDigest -notmatch '^[a-fA-F0-9]{64}$'){
                $scholarChecksum=$scholarRelease.assets|Where-Object name -eq ($scholarAsset.name+'.sha256.txt')|Select-Object -First 1
                $scholarDigest=((Invoke-WebRequest $scholarChecksum.browser_download_url).Content.Trim() -split '\s+')[0]
            }
            $scholarFile=Join-Path $scholarDownloads $scholarAsset.name
            Get-ScholarArchive $scholarAsset.browser_download_url $scholarFile $scholarDigest
            $scholarZip=[IO.Compression.ZipFile]::OpenRead($scholarFile)
            try{$scholarTop=($scholarZip.Entries[0].FullName -split '/')[0]}finally{$scholarZip.Dispose()}
            Expand-ScholarZip $scholarFile
            [IO.File]::WriteAllText($scholarHomeFile,(Join-Path $scholarRuntime $scholarTop),[Text.UTF8Encoding]::new($false))
            if ($scholarCheckoutHome -ne $scholarHomeFile) { Copy-Item -LiteralPath $scholarHomeFile -Destination $scholarCheckoutHome }
            Write-Output 'Verified portable Java21 JDK.'
        }
        mongo {
            if(Get-ChildItem -LiteralPath $scholarRuntime -Directory -Filter 'mongodb-*'|Where-Object {Test-Path -LiteralPath (Join-Path $_.FullName 'bin\mongod.exe')}){Write-Output 'MongoDB already available.';continue}
            $scholarManifest=Invoke-RestMethod 'https://downloads.mongodb.org/current.json'
            $scholarRelease=$scholarManifest.versions|Where-Object version -Like '8.0.*'|Select-Object -First 1
            $scholarAsset=($scholarRelease.downloads|Where-Object {$_.target -eq 'windows' -and $_.arch -eq 'x86_64'}|Select-Object -First 1).archive
            if(-not $scholarAsset.url -or $scholarAsset.sha256 -notmatch '^[a-fA-F0-9]{64}$'){throw 'Invalid official MongoDB metadata.'}
            $scholarName=([uri]$scholarAsset.url).Segments[-1]
            if ($scholarName -cnotmatch '^mongodb-windows-x86_64-8\.0\.[0-9]+\.zip$') { throw 'Unexpected official MongoDB archive name.' }
            $scholarFile=Join-Path $scholarDownloads $scholarName
            $scholarTemporaryArchive=-not (Test-Path -LiteralPath $scholarFile)
            if ($scholarTemporaryArchive) {
                $scholarFile=Join-Path $scholarDownloads ('.mongo-download-' + [guid]::NewGuid().ToString('N') + '.zip')
            }
            try {
                Get-ScholarArchive $scholarAsset.url $scholarFile $scholarAsset.sha256
                Install-ScholarMongo $scholarFile
            } finally {
                if ($scholarTemporaryArchive) {
                    Remove-Item -LiteralPath $scholarFile, "$scholarFile.partial" -ErrorAction SilentlyContinue
                }
            }
            Write-Output ('Verified MongoDB '+$scholarRelease.version)
        }
        kafka {
            if(Test-Path -LiteralPath (Join-Path $scholarRuntime 'kafka_2.13-3.9.1\libs')){Write-Output 'Kafka already available.';continue}
            $scholarName='kafka_2.13-3.9.1.tgz'
            $scholarUrl='https://archive.apache.org/dist/kafka/3.9.1/'+$scholarName
            $scholarChecksum=(Invoke-WebRequest ($scholarUrl+'.sha512')).Content
            $scholarMatch=[regex]::Match($scholarChecksum,'[0-9a-fA-F]{128}')
            $scholarDigest=if($scholarMatch.Success){$scholarMatch.Value}else{([regex]::Matches($scholarChecksum,'\b[0-9a-fA-F]{8}\b').Value)-join ''}
            if($scholarDigest.Length -ne 128){throw 'Invalid official Kafka SHA512.'}
            $scholarFile=Join-Path $scholarDownloads $scholarName
            Get-ScholarArchive $scholarUrl $scholarFile $scholarDigest 'SHA512'
            $scholarEntries=@(& tar.exe -tzf $scholarFile)
            if($LASTEXITCODE -ne 0){throw 'Cannot list Kafka archive.'}
            $scholarPrefix=[IO.Path]::GetFullPath($scholarRuntime).TrimEnd('\')+'\'
            foreach($scholarEntry in $scholarEntries){if([IO.Path]::IsPathRooted($scholarEntry) -or -not ([IO.Path]::GetFullPath((Join-Path $scholarRuntime $scholarEntry))).StartsWith($scholarPrefix,[StringComparison]::OrdinalIgnoreCase)){throw 'Unsafe Kafka archive entry.'}}
            & tar.exe -xzf $scholarFile -C $scholarRuntime
            if($LASTEXITCODE -ne 0){throw 'Kafka extraction failed.'}
            Write-Output 'Verified Kafka3.9.1.'
        }
        hadoop {
            $scholarTarget=Join-Path $scholarRuntime 'hadoop\bin'
            if((Test-Path -LiteralPath (Join-Path $scholarTarget 'hadoop.dll')) -and (Test-Path -LiteralPath (Join-Path $scholarTarget 'winutils.exe'))){Write-Output 'Hadoop Windows libraries already available.';continue}
            $scholarUrl='https://github.com/notepass/hadoop-native-win-libs/releases/download/rel/release-3.4.1/hadoop-win-utils.zip'
            $scholarFile=Join-Path $scholarDownloads 'hadoop-3.4.1-windows.zip'
            Get-ScholarArchive $scholarUrl $scholarFile 'b1bb9daab246845b552a18b73e6c639deea5de79cc8e398315857fd34a5a10c1'
            New-Item -ItemType Directory -Force -Path $scholarTarget|Out-Null
            $scholarZip=[IO.Compression.ZipFile]::OpenRead($scholarFile)
            try{foreach($scholarName in @('hadoop.dll','winutils.exe')){
                $scholarEntries=@($scholarZip.Entries|Where-Object Name -eq $scholarName)
                if($scholarEntries.Count -ne 1){throw 'Unexpected Hadoop archive layout.'}
                [IO.Compression.ZipFileExtensions]::ExtractToFile($scholarEntries[0],(Join-Path $scholarTarget $scholarName),$true)
            }}finally{$scholarZip.Dispose()}
            Write-Output 'Verified Hadoop3.4.1 third-party Windows build: notepass/hadoop-native-win-libs.'
        }
        cloudflared {
            $scholarRelease=Invoke-RestMethod 'https://api.github.com/repos/cloudflare/cloudflared/releases/latest' -Headers @{'User-Agent'='ScholarshipMapCourseProject'}
            $scholarAsset=$scholarRelease.assets|Where-Object name -eq 'cloudflared-windows-amd64.exe'|Select-Object -First 1
            if($scholarAsset.digest -notmatch '^sha256:[a-fA-F0-9]{64}$'){throw 'Official Cloudflare SHA256 unavailable.'}
            $scholarDir=Join-Path $scholarRuntime 'cloudflared'
            New-Item -ItemType Directory -Force -Path $scholarDir|Out-Null
            Get-ScholarArchive $scholarAsset.browser_download_url (Join-Path $scholarDir $scholarAsset.name) ($scholarAsset.digest -replace '^sha256:','')
            @{version=$scholarRelease.tag_name;url=$scholarAsset.browser_download_url;digest=$scholarAsset.digest}|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $scholarDir 'provenance.json') -Encoding utf8
            Write-Output ('Verified cloudflared '+$scholarRelease.tag_name)
        }
    }
}
