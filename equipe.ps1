# equipe.ps1 (v2) - executor da equipe de IAs deste repositorio.
#
# Uso, dentro da pasta do projeto (deixe a janela aberta):
#   powershell -ExecutionPolicy Bypass -File .\equipe.ps1
#
# O Claude grava tarefas em equipe\entrada. O sufixo do arquivo decide a acao.
# Sao so estas cinco acoes fixas; nada do conteudo da tarefa vira comando:
#
#   <nome>.codex.md          Codex, somente leitura (revisao)
#   <nome>.codex-escreve.md  Codex com escrita restrita a esta pasta
#   <nome>.gemini.md         Gemini (agy), sem tela
#   <nome>.build.md          .\gradlew.bat testDebugUnitTest assembleDebug
#   <nome>.commit.md         git add -A + git commit na branch v1.3-equipe
#                            (mensagem = primeira linha do arquivo; NUNCA faz push)
#
# Resposta em equipe\respostas\<nome>.md, log em <nome>.log e um marcador
# <nome>.done ou <nome>.falhou.

param([switch]$Uma)

$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$OutputEncoding = [Text.Encoding]::UTF8

$raiz    = $PSScriptRoot
$entrada = Join-Path $raiz 'equipe\entrada'
$resp    = Join-Path $raiz 'equipe\respostas'
$feito   = Join-Path $raiz 'equipe\feito'
$vivo    = Join-Path $raiz 'equipe\executor.txt'
$branch  = 'v1.3-equipe'
New-Item -ItemType Directory -Force $entrada, $resp, $feito | Out-Null
Set-Location $raiz

function Hora { Get-Date -Format HH:mm:ss }

function Rodar-Build($saida) {
    $jdkTxt = Join-Path $raiz '.jdk-path.txt'
    if (Test-Path $jdkTxt) {
        $jdk = (Get-Content $jdkTxt -TotalCount 1).Trim()
        if ($jdk -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
    }
    & .\gradlew.bat testDebugUnitTest assembleDebug --console=plain 2>&1 |
        ForEach-Object { "$_" } | Out-File -Encoding utf8 $saida
    $codigo = $LASTEXITCODE
    Add-Content -Encoding utf8 -Path $saida -Value "RESULTADO-DO-BUILD exit=$codigo"
    return $codigo
}

function Rodar-Commit($arquivo, $saida) {
    $linha = Get-Content $arquivo -Encoding UTF8 | Where-Object { $_.Trim() } | Select-Object -First 1
    $msg = ("$linha" -replace '^[#\s]+', '' -replace '["`$]', '').Trim()
    if (-not $msg) { $msg = 'equipe: alteracoes' }
    if ($msg.Length -gt 120) { $msg = $msg.Substring(0, 120) }

    $atual = (& git rev-parse --abbrev-ref HEAD 2>&1 | Out-String).Trim()
    $out = @("branch antes: $atual")
    if ($atual -ne $branch) {
        & git rev-parse --verify --quiet "refs/heads/$branch" *> $null
        if ($LASTEXITCODE -eq 0) { $out += (& git checkout $branch 2>&1 | ForEach-Object { "$_" }) }
        else { $out += (& git checkout -b $branch 2>&1 | ForEach-Object { "$_" }) }
    }
    $out += (& git add -A 2>&1 | ForEach-Object { "$_" })
    $out += (& git commit -m $msg 2>&1 | ForEach-Object { "$_" })
    $codigo = $LASTEXITCODE
    $out += '--- git log'
    $out += (& git log --oneline -5 2>&1 | ForEach-Object { "$_" })
    $out += '--- git status'
    $out += (& git status --short 2>&1 | ForEach-Object { "$_" })
    $out += "RESULTADO-DO-COMMIT exit=$codigo"
    $out | Out-File -Encoding utf8 $saida
    return $codigo
}

Write-Host "Equipe (v2) pronta em $raiz"
Write-Host "Aguardando tarefas em equipe\entrada. Ctrl+C para parar."

while ($true) {
    "vivo $(Get-Date -Format o)" | Out-File -Encoding ascii $vivo
    $tarefas = Get-ChildItem $entrada -Filter *.md | Sort-Object Name
    foreach ($t in $tarefas) {
        $nome  = $t.BaseName
        $saida = Join-Path $resp "$nome.md"
        $log   = Join-Path $resp "$nome.log"
        $rel   = "equipe/entrada/$($t.Name)"
        $pedido = "Leia AGENTS.md e CONTEXTO.md. Depois leia $rel e faca exatamente o que esse arquivo pede. Responda em portugues."
        Remove-Item (Join-Path $resp "$nome.done"), (Join-Path $resp "$nome.falhou") -ErrorAction SilentlyContinue
        $codigo = 0

        Write-Host ("[{0}] Rodando {1} ..." -f (Hora), $t.Name)

        if ($nome -like '*.codex-escreve') {
            codex exec --skip-git-repo-check --sandbox workspace-write -c model_reasoning_effort=medium -o $saida $pedido 2>&1 |
                ForEach-Object { "$_" } | Out-File -Encoding utf8 $log
        }
        elseif ($nome -like '*.codex') {
            codex exec --skip-git-repo-check -c model_reasoning_effort=medium -o $saida $pedido 2>&1 |
                ForEach-Object { "$_" } | Out-File -Encoding utf8 $log
        }
        elseif ($nome -like '*.gemini') {
            agy -p $pedido 2> $log | Out-File -Encoding utf8 $saida
        }
        elseif ($nome -like '*.build') {
            $codigo = Rodar-Build $saida
        }
        elseif ($nome -like '*.commit') {
            $codigo = Rodar-Commit $t.FullName $saida
        }
        else {
            "Sufixo desconhecido" | Out-File -Encoding utf8 $log
            $codigo = 1
        }

        Move-Item $t.FullName (Join-Path $feito $t.Name) -Force
        $vazia = (-not (Test-Path $saida)) -or ((Get-Item $saida).Length -eq 0)
        if ($vazia -or $codigo -ne 0) {
            "falhou exit=$codigo" | Out-File -Encoding ascii (Join-Path $resp "$nome.falhou")
            Write-Host ("[{0}] FALHOU: {1}" -f (Hora), $t.Name) -ForegroundColor Yellow
        }
        else {
            "ok" | Out-File -Encoding ascii (Join-Path $resp "$nome.done")
            Write-Host ("[{0}] Concluido: {1}" -f (Hora), $t.Name)
        }
        "vivo $(Get-Date -Format o)" | Out-File -Encoding ascii $vivo
    }
    if ($Uma) { break }
    Start-Sleep -Seconds 5
}
