# =====================================================================
#  Correcteur FR - build en une commande
#
#  Utilisation (clic droit sur le dossier > Ouvrir dans le Terminal) :
#      .\build.ps1
#
#  Le script :
#    1. verifie que Java 21 est installe
#    2. telecharge Gradle la premiere fois (une seule fois)
#    3. compile le mod
#    4. copie le .jar dans ton dossier mods
# =====================================================================

$ErrorActionPreference = "Stop"
Set-Location -Path $PSScriptRoot

$GradleVersion = "8.14"

function Etape($texte) {
    Write-Host ""
    Write-Host ">> $texte" -ForegroundColor Cyan
}

function Echec($texte) {
    Write-Host ""
    Write-Host "ERREUR : $texte" -ForegroundColor Red
    Write-Host ""
    Read-Host "Appuie sur Entree pour fermer"
    exit 1
}

# ---------------------------------------------------------------------
# 1. Java 21 : on cherche partout, pas seulement dans le PATH
# ---------------------------------------------------------------------
Etape "Verification de Java"

function Get-JavaMajor($jdkRoot) {
    # a) le fichier "release" a la racine du JDK contient JAVA_VERSION="21.0.12"
    $release = Join-Path $jdkRoot "release"
    if (Test-Path $release) {
        $ligne = Select-String -Path $release -Pattern 'JAVA_VERSION="?(\d+)' -ErrorAction SilentlyContinue |
                 Select-Object -First 1
        if ($ligne) { return [int]$ligne.Matches[0].Groups[1].Value }
    }
    # b) sinon on lance java. Attention : java ecrit -version sur stderr, ce qui
    #    devient une erreur bloquante si ErrorActionPreference vaut Stop.
    $exe = Join-Path $jdkRoot "bin\java.exe"
    if (-not (Test-Path $exe)) { return 0 }
    $ancienEAP = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $sortie = (& $exe -version 2>&1 | ForEach-Object { $_.ToString() }) -join "`n"
        if ($sortie -match 'version "?(\d+)') { return [int]$Matches[1] }
    } catch {
    } finally {
        $ErrorActionPreference = $ancienEAP
    }
    return 0
}

$jdkHome = $null

# a) JAVA_HOME s'il est defini et valide
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    if ((Get-JavaMajor $env:JAVA_HOME) -ge 21) {
        $jdkHome = $env:JAVA_HOME
        Write-Host "   Trouve via JAVA_HOME : $jdkHome"
    }
}

# b) le java du PATH, a condition que ce soit un JDK
if (-not $jdkHome) {
    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if ($cmd) {
        $bin = Split-Path $cmd.Source -Parent
        $jdkRacine = Split-Path $bin -Parent
        if ((Test-Path (Join-Path $bin "javac.exe")) -and ((Get-JavaMajor $jdkRacine) -ge 21)) {
            $jdkHome = $jdkRacine
            Write-Host "   Trouve dans le PATH : $jdkHome"
        }
    }
}

# c) fouille des emplacements d'installation habituels
if (-not $jdkHome) {
    Write-Host "   Pas dans le PATH, recherche sur le disque..."
    $racines = @(
        "$env:ProgramFiles\Eclipse Adoptium",
        "$env:ProgramFiles\Java",
        "$env:ProgramFiles\Microsoft",
        "$env:ProgramFiles\Amazon Corretto",
        "$env:ProgramFiles\Zulu",
        "${env:ProgramFiles(x86)}\Eclipse Adoptium",
        "$env:LOCALAPPDATA\Programs\Eclipse Adoptium"
    )
    foreach ($racine in $racines) {
        if (-not (Test-Path $racine)) { continue }
        $candidats = Get-ChildItem -Path $racine -Directory -ErrorAction SilentlyContinue |
                     Sort-Object Name -Descending
        foreach ($c in $candidats) {
            $javac = Join-Path $c.FullName "bin\javac.exe"
            if (Test-Path $javac) {
                $v = Get-JavaMajor $c.FullName
                if ($v -ge 21) {
                    $jdkHome = $c.FullName
                    Write-Host "   Trouve : $jdkHome (Java $v)"
                    break
                }
            }
        }
        if ($jdkHome) { break }
    }
}

if (-not $jdkHome) {
    Echec @"
Aucun JDK 21 (ou plus recent) trouve sur cette machine.

Points a verifier :
  1. As-tu bien installe le JDK et pas seulement le JRE ?
     Le dossier doit contenir bin\javac.exe (pas seulement bin\java.exe).
  2. As-tu ouvert un NOUVEAU terminal apres l'installation ?
  3. Sinon, telecharge le .msi 'JDK 21 - Windows x64' ici :
     https://adoptium.net/temurin/releases/?version=21

Si Java est installe ailleurs, indique le chemin a la main avant de relancer :
  `$env:JAVA_HOME = "C:\chemin\vers\jdk-21"
"@
}

# On force Gradle a utiliser ce JDK pour cette session, quoi qu'il y ait dans le PATH.
$jdkHome = $jdkHome.TrimEnd('\')
Write-Host "   JDK retenu : $jdkHome" -ForegroundColor Green
$env:JAVA_HOME = $jdkHome
$env:Path = (Join-Path $jdkHome "bin") + ";" + $env:Path

# ---------------------------------------------------------------------
# 2. Gradle (bootstrap la premiere fois)
# ---------------------------------------------------------------------
$wrapperJar = Join-Path $PSScriptRoot "gradle\wrapper\gradle-wrapper.jar"

if (-not (Test-Path $wrapperJar)) {
    Etape "Premiere execution : installation de Gradle $GradleVersion (~130 Mo, une seule fois)"

    $zip = Join-Path $env:TEMP "gradle-$GradleVersion-bin.zip"
    $dest = Join-Path $env:TEMP "gradle-bootstrap"

    if (-not (Test-Path $zip)) {
        $url = "https://services.gradle.org/distributions/gradle-$GradleVersion-bin.zip"
        Write-Host "   Telechargement depuis $url"
        try {
            $ProgressPreference = 'SilentlyContinue'
            Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
        } catch {
            Echec "Impossible de telecharger Gradle. Verifie ta connexion / ton antivirus."
        }
    }

    if (-not (Test-Path (Join-Path $dest "gradle-$GradleVersion"))) {
        Write-Host "   Decompression..."
        Expand-Archive -Path $zip -DestinationPath $dest -Force
    }

    $gradleBat = Join-Path $dest "gradle-$GradleVersion\bin\gradle.bat"
    if (-not (Test-Path $gradleBat)) { Echec "Gradle introuvable apres decompression." }

    Write-Host "   Generation du wrapper..."
    & $gradleBat wrapper --gradle-version $GradleVersion --no-daemon
    if ($LASTEXITCODE -ne 0) { Echec "La generation du wrapper a echoue." }
}

# ---------------------------------------------------------------------
# 3. Compilation
# ---------------------------------------------------------------------
Etape "Compilation du mod (la premiere fois prend quelques minutes : Gradle telecharge Minecraft et les mappings)"

& (Join-Path $PSScriptRoot "gradlew.bat") build --no-daemon
if ($LASTEXITCODE -ne 0) {
    Echec @"
La compilation a echoue.
Cause la plus frequente : les versions dans gradle.properties ne correspondent pas.
Va sur https://fabricmc.net/develop/ , choisis ta version de Minecraft,
et recopie les 4 lignes (yarn / loader / fabric api) dans gradle.properties.
"@
}

# ---------------------------------------------------------------------
# 4. Installation dans le dossier mods
# ---------------------------------------------------------------------
Etape "Recuperation du jar"

$jar = Get-ChildItem -Path (Join-Path $PSScriptRoot "build\libs") -Filter "*.jar" |
       Where-Object { $_.Name -notmatch "-sources|-dev" } |
       Sort-Object LastWriteTime -Descending |
       Select-Object -First 1

if (-not $jar) { Echec "Aucun jar trouve dans build\libs." }

Write-Host "   $($jar.FullName)" -ForegroundColor Green

$mods = Join-Path $env:APPDATA ".minecraft\mods"
if (-not (Test-Path $mods)) {
    New-Item -ItemType Directory -Path $mods -Force | Out-Null
    Write-Host "   Dossier mods cree : $mods"
}

Copy-Item -Path $jar.FullName -Destination $mods -Force

Write-Host ""
Write-Host "==============================================" -ForegroundColor Green
Write-Host " Termine !" -ForegroundColor Green
Write-Host " Le mod a ete copie dans :" -ForegroundColor Green
Write-Host "   $mods" -ForegroundColor Green
Write-Host ""
Write-Host " Il te faut aussi Fabric API dans le meme dossier :" -ForegroundColor Yellow
Write-Host "   https://modrinth.com/mod/fabric-api" -ForegroundColor Yellow
Write-Host "==============================================" -ForegroundColor Green
Write-Host ""
Read-Host "Appuie sur Entree pour fermer"
