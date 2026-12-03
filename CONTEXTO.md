# AutoClique Live — contexto do projeto

## O que é
Clicador automático para Android (Kotlin, Views + ViewBinding, minSdk 26,
targetSdk 36). O usuário marca pontos na tela, define o intervalo de cada um
e o app toca sozinho, por cima de outros apps. Diferencial: gatilho por cor,
que só toca quando o pixel do ponto bate com a cor gravada.
Repositório: github.com/LJCGJ/autoclique-live. Distribuído pela Play Store.
O README.md descreve o uso e a organização do código.

## Versões
- v1.2 (versionCode 3): enviada para revisão na Play em 2026-12-02.
- v1.3: em andamento. Escopo ainda aberto; a primeira rodada da equipe serve
  para levantar e priorizar o que entra.

## Restrições que valem para qualquer sugestão
- Sem permissão de internet. O app não envia nada para fora do aparelho.
- Política da Play para AccessibilityService e MediaProjection: nada que
  amplie o uso dessas permissões além de tocar e ler a cor de um ponto.
- Sem novas dependências pesadas. Hoje são só AndroidX, Material e coroutines.
- Textos sempre em inglês (values) e português (values-pt).
- Lógica nova que dê para testar sem Android vai com teste JUnit em app/src/test.

## Equipe
- Claude: principal. Lê tudo, decide, escreve e integra o código.
- Codex: revisão técnica do Kotlin.
- Gemini: experiência de uso, produto e textos da loja.
- Leonardo: dono do app. Escolhe o que entra, compila e testa no aparelho.

## Como a equipe roda
O Claude grava uma tarefa por arquivo em equipe/entrada/. O script equipe.ps1
executa cada uma conforme o sufixo e grava o resultado em equipe/respostas/:
- .codex.md: Codex, somente leitura (revisão)
- .codex-escreve.md: Codex com escrita restrita a esta pasta
- .gemini.md: Gemini, sem tela
- .build.md: testes JUnit e APK de debug pelo Gradle
- .commit.md: commit local na branch v1.3-equipe (nunca faz push)
O Claude lê as respostas e registra as decisões aqui.

## Estado atual
2026-12-03 — Branch v1.3-equipe, enviada ao GitHub pelo Leonardo até o commit
dos itens 1 e 2. Prontos: itens 1, 2 e 5. Cada um compila e passa nos testes
na máquina do Leonardo e no Linux do Claude (testes, lint, debug e release com
R8), e foi revisado pelo Codex. Falta o teste no aparelho.
O item 4 saiu da v1.3 (ver Decisões). Próximo: itens 7 e 8.

## Candidatos para a v1.3 (ordem sugerida pelo Claude)

Correções:
1. Cor errada depois de mover a mira. Uma cor recém-gravada sobrevive ao
   movimento, e ao mover um ponto existente o confirmPoint() recupera a cor
   antiga (OverlayService.kt 332 e 403). Conferido pelo Claude. Pequeno.
2. Editor deixa salvar "só clicar quando a cor bater" sem cor gravada
   (MainActivity.kt ~567, apontado pelo Gemini). Pequeno.
3. Bot pode iniciar depois de Encerrar se o consentimento de captura estava
   pendente (OverlayService.kt 124, ProjectionRequestActivity.kt 61,
   CaptureService.kt 84, apontado pelo Codex). Médio.
4. Rotação de 180 graus passa pela checagem, que só compara largura e altura
   (AutoClicker.kt 285). Conferido pelo Claude. Médio, com teste JUnit.
5. Importação aceita valores fora de faixa (versão fracionária, coordenadas
   gigantes, intervalos até Long.MAX_VALUE) em Backup.kt e ClickPoint.kt.
   Médio, com teste JUnit.
6. Captura pode ficar ligada sem nenhum ponto por cor, o que contradiz o texto
   da divulgação; e tocar em "OK" na linha da captura a desliga sem aviso.
   Risco na revisão da Play. Médio.

Experiência de uso:
7. Mira destravada: mover o painel entre rodapé e topo e recolher a mira para
   o usuário abrir o app alvo (overlay_picker.xml). Pequeno.
8. Permissões: separar obrigatórias de opcionais, recolher o bloco quando
   estiver tudo certo e explicar a captura antes do aviso do Android. Pequeno.
9. Polimento: confirmar ao excluir ponto, tocar na linha para editar, textos
   field_poll, bot_limits_help, bot_limit_invalid, empty_points. Pequeno.

Para depois da v1.3: execução dos pontos em sequência, menu rápido na bolha,
laço que dorme até o próximo prazo, estado observável dos serviços.

## Decisões
- 2026-12-03 — Item 5: Backup.decode lê números com wholeNumber() em vez de
  optInt. Coordenada fora de 0..MAX_COORD, limite de bot acima de Int, cor fora
  de faixa e tamanho de tela pela metade recusam o arquivo. Gatilho por cor sem
  cor continua ligado (sem cor ele não dispara; desligar faria tocar às cegas).
  Teto de intervalo de um ano. Importação que estoura o acervo é recusada.
- 2026-12-03 — Item 4 (rotação de 180 graus) sai da v1.3. Numa rotação de 180
  graus o sistema de coordenadas da tela continua o mesmo; o alvo só se desloca
  pela diferença de recorte e de barra de navegação entre os dois lados.
  Pausar em toda rotação diferente da gravada quebraria quem marca num lado e
  usa no outro. Fica para depois, comparando os recortes em vez da rotação.
- 2026-12-03 — Aceito: aviso de lint PluralsCandidate em backup_limite (a
  mensagem mostra limites fixos, não quantidades).
- 2026-12-03 — Itens 1 e 2: a cor da mira fica presa ao pixel em que foi lida
  (classe PickedColor). Confirmar é bloqueado quando o ponto usa gatilho por
  cor e não há cor válida para a posição. Mover um ponto apaga a cor guardada.
  O editor não deixa ligar o gatilho sem cor (ClickPoint.hasColor).
- 2026-12-03 — Ficou para o item 5: a importação ainda aceita useColor ligado
  com targetColor zero, e o motor ignora o alfa ao comparar (Codex, tarefa 021).
- 2026-12-03 — Leonardo deu autonomia ao Claude para decidir o escopo e
  conduzir a equipe. Entram na v1.3 os itens 1, 2, 4, 5, 7 e 8. Os itens 3 e 6
  mexem no ciclo de vida da captura e ficam para uma versão própria.
- 2026-12-03 — Todo o trabalho da equipe vai em commits locais na branch
  v1.3-equipe. Ninguém faz push: quem publica é o Leonardo.
- 2026-12-03 — Tarefas do Gemini listam os arquivos um a um e proíbem comandos
  de shell: no modo sem tela o agy nega a permissão "command" e devolve
  resposta vazia (foi o que aconteceu na tarefa 002).
- 2026-12-03 — Codex e Gemini rodam só com leitura nas tarefas de revisão.

## Próximos passos
1. Leonardo escolhe os itens da v1.3
2. Implementar item a item, com revisão do Codex em cada mudança
3. Leonardo compila e testa no aparelho
