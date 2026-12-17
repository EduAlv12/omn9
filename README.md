# Omn9

Painel de botões no tablet/celular que comanda o PC Windows pelo Wi-Fi.
Você monta sua própria grade de atalhos: abrir programas e sites, teclas,
volume, captura, bloquear o PC e mais.

## Sistema visual

Identidade derivada da logo oficial (letras arredondadas com quadradinho
vazado, 9 de grade squircle, azul bebê `#A9D6E5` → violeta), em vez de
visual genérico de dashboard:

- **Fundo** quase preto azulado, com brilhos contidos da marca e a grade
  de pontinhos do 9 desvanecendo para baixo; uniforme até o fim da página.
- **Cartões de atalho** com desenho próprio: superfície escura refinada,
  fio luminoso no topo na cor do atalho e ícone dentro de um tile
  squircle tingido pela mesma cor; cantos squircle consistentes em tudo.
- **Quadradinho da logo** como marcador dos rótulos de grupo; tipografia
  do sistema com hierarquia forte (rótulos em caixa alta espaçados,
  títulos com peso e espaçamento trabalhados).
- **Paleta profissional**: superfícies em camadas sutis, azul bebê e
  violeta como acentos contidos (sem neon), texto de contraste alto.
- Cabeçalho, editor, predefinições, menu, modal e toast seguem o mesmo
  sistema; o modo edição continua inconfundível (fundo mais violeta,
  faixa da marca no topo, selo "Modo edição").
- **Performance continua lei**: zero desfoque de fundo, gradientes
  estáticos baratos e animações só com `transform`/`opacity`, para rodar
  suave até em computador fraco. A logo oficial (PNG transparente)
  permanece no topo.

## Como rodar

### Jeito definitivo: Omn9.exe (sem janela preta)

O `.exe` roda sem janela de console, com **ícone na bandeja do sistema**
(perto do relógio) e opção de **iniciar com o Windows**. Como o
PyInstaller não gera executável de Windows a partir de outro sistema,
o `Omn9.exe` nasce no próprio PC, num clique:

1. Renomeie `build_exe.bat.txt` para `build_exe.bat` (apague o `.txt`).
2. Dê dois cliques. Ele cria um ambiente isolado, baixa o PyInstaller
   (precisa de internet na primeira vez) e gera o `Omn9.exe` nesta pasta,
   um arquivo só, com a logo como ícone.
3. Dê dois cliques no `Omn9.exe`. Na **primeira abertura** (ou enquanto
   nenhum aparelho estiver pareado), abre uma **janelinha do próprio
   Omn9** — não o navegador — **"Conecte seu aparelho"**, com a logo,
   o **QR code** grande, o código de 6 dígitos, o endereço de rede e
   os botões **Abrir painel**, **Novo código** e **Fechar**. O código
   mostra a validade e renova sozinho ao vencer; quando o aparelho
   conecta, a janela avisa. Fechar a janela não desliga nada: o Omn9
   continua na bandeja. Depois de configurado, ele abre quieto na
   bandeja, sem incomodar. **Botão direito no ícone** mostra o menu:
   **Abrir painel**, **Parear aparelho (QR code)** (reabre/foca a
   janelinha nativa), **Endereço e código de pareamento**, **Iniciar
   com o Windows** (liga/desliga) e **Sair**.
4. No tablet/celular, no **mesmo Wi-Fi**, **escaneie o QR code** com a
   câmera — o painel abre já pareando. Sem câmera, abra o endereço
   mostrado (por exemplo `http://192.168.0.10:8199`) e digite o
   código de 6 dígitos.

Os seus dados (`atalhos.json`, aparelhos pareados, ícones enviados)
ficam na mesma pasta do `Omn9.exe`. O Windows pode avisar que o
programa é de um editor desconhecido (não tem assinatura digital):
clique em "Mais informações" → "Executar assim mesmo".

### Jeito de desenvolvimento: Python

1. Tenha o Python instalado no PC.
2. Renomeie `iniciar.bat.txt` para `iniciar.bat` (apague o `.txt`).
3. Dê dois cliques em `iniciar.bat`. Uma janela preta abre mostrando o
   endereço do tablet. Ela precisa ficar aberta (pode minimizar);
   fechar para o Omn9. (Também dá para rodar
   `python servidor.py --bandeja` para testar a bandeja sem o `.exe`.)

## Pareamento de aparelhos

Só aparelhos **pareados** leem a grade e comandam o PC — estar no
Wi-Fi não basta mais. **Parear é escanear o QR code**: ele aparece na
**janela nativa do Omn9** ao executar o `.exe` (e de novo em
**Parear aparelho (QR code)** no menu da bandeja), na tela de
boas-vindas do PC e no botão **Aparelhos** no topo do painel
(um QR novo para cada aparelho, quantos quiser; o caminho antigo,
Editar atalhos → Configurações → Aparelhos, continua funcionando). A câmera
do celular/tablet lê e o painel abre já pareando. Alternativa manual:
abrir o endereço no aparelho, tocar em **Pedir código no PC** e digitar
o **código de 6 dígitos** mostrado ao lado do QR. O código (QR ou
digitado) é de **uso único**, vale **5 minutos**, tem limite de
tentativas e o QR só é gerado no próprio PC (ou com autorização) —
ninguém na rede gera QR por você. Cada aparelho recebe uma credencial
própria, guardada nele (navegador/PWA; no app Android, no
`SharedPreferences` do app, sobrevivendo à limpeza do navegador) e no
PC fica só o hash, com nome, permissões e **revogar** em Aparelhos.
O token administrativo continua existindo internamente como opção
avançada, mas ninguém precisa lidar com ele no uso normal.

No próprio PC o acesso é sempre livre, então você nunca fica trancado
fora. No botão **Aparelhos** dá para ver quem está pareado e
**revogar** o acesso na hora (nessa tela, de outro aparelho, é pedido o
token administrativo). Quem já usava o Omn9 antes do pareamento só
precisa parear uma vez na primeira abertura após atualizar; a grade
existente não é apagada.

## Conexão e reconexão

O topo do painel mostra o estado da conexão: **Conectado**,
**Reconectando…** ou **Sem conexão**. Se o PC dormir, o Omn9 fechar ou
o endereço mudar, aparece o aviso **"Não achei o PC"** com a ordem do
que conferir (PC ligado e acordado, Omn9 aberto nele, mesmo Wi-Fi) e o
botão **Tentar endereços conhecidos**, que sonda os endereços que já
funcionaram neste aparelho e navega para o que responder. A página
tenta reconectar sozinha (com espera crescente entre tentativas); ao
voltar, a grade recarrega. Toque sem conexão avisa que **não** foi
executado, em vez de falhar em silêncio. No app Android a descoberta
UDP acha o PC pelo nome mesmo com IP novo, sem botão nenhum.

## Primeiro uso

Instalação nova nasce com a grade vazia e uma tela de **boas-vindas**.
Ao executar o `.exe` pela primeira vez, abre a **janela nativa
"Conecte seu aparelho"** do próprio programa, com o **QR code** de
pareamento, o código de 6 dígitos e o endereço de rede — sem jogar a
pessoa no navegador (ele só entra como reserva, se a janela não
puder abrir). A tela web **"Omn9 está rodando"** continua existindo,
com o QR, o endereço grande copiável e botões para **predefinição**,
**grade ideal** e **editor**.
No aparelho, as boas-vindas oferecem predefinição, começar do zero,
grade ideal ou o **tour rápido** dos gestos (tocar executa;
segurar/botão direito abre o menu; reorganizar arrasta; puxar a borda
redimensiona; o que fazer se não achar o PC). O tour pode ser pulado e
reaberto a qualquer momento no botão **Ajuda**. Quem já tem
`atalhos.json` e aparelho pareado não é incomodado e mantém a grade
como está.

## Como editar os atalhos

- Toque em **Editar atalhos** (no PC ou no tablet). A tela muda de cara
  para você saber que está editando: título **Editar atalhos** com selo
  **Modo edição**, fundo mais roxo, faixa de destaque no topo e botão
  **← Voltar ao painel** em destaque (no reorganizar, o título vira
  **Reorganizar grade** e o botão **Concluir** sai do modo).
- **Novo atalho** abre um passo a passo simples, sem pop-ups do navegador:
  1. Escolha o tipo em cartões grandes: **Programa do PC**, **Site**,
     **Tecla ou combinação** ou **Função pronta**.
  2. **Programa do PC**: o Omn9 lista os programas do computador separados
     por categoria — **Do Windows** (já vêm com o sistema), **Instalados**
     (programas de terceiros) e **Microsoft Store** — com contagem em cada
     aba, busca (funciona sem acento) dentro da categoria escolhida e o
     ícone real de cada um. Em "Todos" a lista vem agrupada por categoria;
     numa categoria só, agrupada de A a Z. Toque no programa e o nome e o
     ícone já vêm preenchidos. Se não achar, há a opção manual (avançado)
     para digitar o comando.
  3. **Função pronta**: catálogo grande organizado por grupos — Som e
     mídia (volume, mudo, play/pausar, faixas), Tela (brilho, captura,
     projetar, lupa, teclado virtual), Janelas (área de trabalho, visão
     de tarefas, encaixar, áreas de trabalho virtuais), Arquivos e pastas
     (Downloads, Documentos, Lixeira...), Sistema e ferramentas
     (Configurações, Wi-Fi, Bluetooth, Calculadora, Bloco de Notas...) e
     Energia (bloquear, suspender, hibernar, sair, reiniciar, desligar).
     As ações destrutivas (desligar, reiniciar, sair, suspender, hibernar
     e esvaziar a Lixeira) pedem confirmação na página antes de executar.
     Observações: brilho só funciona em telas com controle de brilho
     (notebooks); hibernar exige a hibernação ativada no Windows;
     suspender pode hibernar em vez de suspender se a hibernação estiver
     ativada; emojis (Win+.) e área de transferência (Win+V) dependem do
     recurso estar ativado no Windows; play/pausar e faixas controlam o
     aplicativo de mídia que estiver tocando.
  4. **Site**: digite o endereço (pode ser sem `https://`).
     **Tecla**: escolha uma combinação pronta ou capture a sua no teclado.
  5. Veja a **prévia** do botão como ficará na grade, ajuste nome, cor e
     ícone se quiser, e salve.
- **Menu do atalho**: clique com o **botão direito do mouse** num atalho
  pronto (ou **segure pressionado** com o dedo) e abre a janelinha do
  Omn9 com **Editar**, **Tamanho** (Normal, Largo, Alto ou Grande),
  **Reorganizar grade** e **Apagar** — funciona no painel normal e no
  editor, sem menu do navegador. **Editar** usa o mesmo passo a passo;
  **Apagar** pede confirmação numa janelinha do próprio Omn9. Toque fora
  ou aperte Esc para fechar o menu.
- **Reorganizar**: em **Editar atalhos → Reorganizar** (ou pelo menu do
  atalho), os cartões ficam limpos, só ícone e nome, sem botões, e as
  **linhas da grade** aparecem. A grade é lógica, fixa de **6 colunas**,
  com **posição livre**: **arraste** o atalho com o mouse ou o dedo para
  **qualquer célula**, mesmo longe dos outros — os espaços vazios são
  preservados no painel, mesmo com só dois atalhos. A prévia mostra onde
  ele vai encaixar; **ao arrastar sobre outros atalhos, eles abrem
  espaço deslizando** para a célula livre mais próxima (prévia viva do
  novo arranjo, como na tela inicial do celular) e, ao soltar, todas as
  posições novas são salvas juntas. As animações são suaves: o cartão
  segue o dedo/mouse com leve atraso elástico e desliza até a célula
  com duração proporcional à distância. Para
  **redimensionar**, puxe a **borda** do cartão (direita, baixo ou o
  canto), como numa janela: o tamanho encaixa nos padrões da grade —
  **Normal** (1x1), **Largo** (2x1), **Alto** (1x2) e **Grande** (2x2) —
  e o cartão se molda à nova forma com animação suave; se o novo
  tamanho invadir um vizinho, ele não aplica. Soltou, salvou no
  `atalhos.json` (cada atalho guarda `coluna`, `linha` e `tamanho`;
  grades antigas sem posição são migradas automaticamente em ordem de
  leitura, e sobreposições são resolvidas sem perder atalho). Em telas
  estreitas as 6 colunas continuam, com células menores, para a posição
  nunca quebrar — tablet em paisagem é o ideal. **Concluir** sai do
  modo reorganizar; **Novo atalho** continua acessível (nasce na
  primeira célula livre). Fora do modo de edição, tocar continua
  executando.
- Aparelho pareado edita normalmente. Sem pareamento, a edição pede o
  **token administrativo** (bandeja → *Endereço e código de pareamento*,
  ou na janela do servidor). Editando no próprio PC, não pede nada. Sem
  autorização, nada é alterado — e cancelar desfaz a alteração na tela.
- **Desfazer**: em **Editar atalhos → Configurações → Backup** ou **Ctrl+Z** volta a
  última alteração da grade (apagar, mover, redimensionar, editar ou
  aplicar predefinição). O histórico (até 20 versões) mora **no PC**,
  em `.omn9-historico.json`, então sobrevive a fechar o navegador e o
  Omn9.
- **Exportar/Importar**: em **Configurações → Backup**, **Exportar** baixa o
  `omn9-atalhos.json` com a grade **e os ícones personalizados
  embutidos** (backup inteiro, para levar a outro PC) e **Importar**
  substitui grade e ícones pelo arquivo, com confirmação antes — e dá
  para desfazer depois. Ícones do backup só são gravados dentro de
  `icons/`, com formato e tamanho limitados.
- **Editor enxuto**: no topo, **Novo atalho**, **Reorganizar** e
  **Configurações** (sempre visível, sem rolar a página), depois as abas
  e a grade. O resto mora em **Configurações**, uma tela por vez:
  **Páginas**, **Começar rápido** (predefinições e grade ideal),
  **Aparelhos**, **Backup** (desfazer/exportar/importar) e **Ajuda**.
- **Predefinições por perfil** (em **Editar atalhos → Configurações → Começar rápido**):
  grades prontas para **Essenciais**, **Programador**, **Entretenimento**,
  **Estudos**, **Trabalho e escritório** e **Jogos**, para não montar um
  por um. Cada perfil mostra a **prévia** da grade e a lista do que
  **entra** e do que **fica de fora** neste PC: programa do perfil só
  entra se estiver instalado (com o ícone real dele); se não estiver,
  entra a versão web quando houver (avisado na prévia) ou fica de fora —
  nunca nasce botão quebrado. Ao aplicar, escolha **Adicionar aos meus**
  (entra abaixo da sua grade, pulando os que já existem) ou
  **Substituir tudo** (pede confirmação, porque apaga os atalhos atuais).
  Sem o token, nada é alterado, como no resto do editor.

### Detecção de programas e privacidade

Como o servidor do Omn9 roda no próprio PC, ele consegue enxergar os
programas instalados sem precisar de `.exe` (o `.exe` da Etapa 2 só
empacota tudo). A lista vem dos atalhos do Menu Iniciar e dos apps da
Microsoft Store, e os ícones são extraídos dos próprios programas na
**maior resolução disponível** (até 256x256, via `PrivateExtractIcons`;
o método padrão do Windows pegava 32px e borrava) e guardados em
`icons/programas/v2/` — a pasta versionada invalida os ícones borrados
de versões anteriores, inclusive nos atalhos já criados. Essa lista **só é entregue** para quem
está no próprio PC ou apresenta o token administrativo ou está pareado — nenhum aparelho da
rede vê seus programas sem autorização.

## Tempo de resposta

Tocar num botão responde na hora: o botão acende no toque, a página
recebe a confirmação antes de a ação rodar no PC (a execução vai em
segundo plano) e a conexão com o PC é reaproveitada entre toques.
Teclas, volume e mídia vão **direto ao Windows** (`SendInput` via
`ctypes`), sem abrir um PowerShell novo a cada toque — era o maior
atraso, e o volume abria três de uma vez. Programas, sites e pastas
abrem sem o `cmd.exe` intermediário quando o comando é simples
(comandos complexos digitados por você continuam indo pelo shell, como
antes). A grade fica em cache na memória e a lista de programas é
detectada em segundo plano ao iniciar, para o editor abrir já pronto.
Só continuam usando PowerShell o brilho da tela e esvaziar a Lixeira,
que não têm caminho direto — e mesmo esses não seguram a página.

## Páginas, busca e colunas adaptáveis

- **Páginas (abas)**: a grade pode ter até 12 páginas — por exemplo
  Principal, Jogos, Trabalho. No painel, toque na aba ou **deslize
  para o lado** para trocar. Em **Editar atalhos → Configurações → Páginas** dá para **criar**,
  **renomear**, **apagar** (com confirmação; dá para desfazer) e
  **reordenar** as páginas (◀ / ▶). Cada atalho pertence a uma
  página; pelo **menu do atalho** (botão direito/segurar) dá para
  **mover para outra página**. Editor e reorganizar funcionam por
  página. Grades antigas migram sozinhas: tudo cai na página
  **Principal**, sem perder posição nem tamanho.
- **Busca**: no topo do painel, digite parte do nome (funciona **sem
  acento**) e toque no resultado — o Omn9 vai até a página dele e
  destaca o cartão.
- **Colunas adaptáveis**: a posição guardada é sempre a da **grade
  lógica de 6 colunas**, com buracos preservados. A **exibição** se
  adapta à largura: celular em pé mostra **3 colunas**, tablet em pé
  **4**, tablet deitado/monitor **6**. Em 6 colunas você vê a posição
  exata; em menos, os atalhos são empacotados em ordem de leitura
  (cima para baixo, esquerda para direita), preservando tamanho e
  ordem, **sem alterar o que está guardado** — voltar para a tela
  larga restaura o desenho original. Reorganizar continua com linhas
  de grade e encaixe em qualquer tela; em tela estreita, arrastar
  muda a **ordem** e a grade lógica é regravada empacotada nessa
  ordem (em tela larga, posição livre exata como sempre).

## Permissões por aparelho e modo família

Em **Editar atalhos → Configurações → Aparelhos**, cada aparelho pareado tem:

- **Permissão**: *Só executar* ou *Executar e editar*. Aparelho só
  executar nem vê o botão de editar — e o servidor recusa edição
  mesmo se tentarem por fora.
- **Bloquear destrutivas**: o aparelho não executa desligar, reiniciar,
  sair da conta, suspender, hibernar nem esvaziar a Lixeira (o servidor
  responde com erro claro; não é só esconder botão).
- **Modo família**: perfil restrito rápido — só executar e sem
  destrutivas, ideal para o tablet da sala.

Aparelhos pareados antes desta versão continuam como estavam
(executar + editar, sem bloqueio) até você mudar.

## Grade ideal por questionário

Em **Editar atalhos → Configurações → Começar rápido → Grade ideal ✨** (e nas boas-vindas do primeiro
uso), 4 perguntas — o que você mais faz no PC, quantos atalhos quer,
se inclui controles de energia e se pode usar a lista de programas
instalados — montam uma grade sob medida com **regras locais
transparentes**: perfil de uso + programas reais detectados (com ícone,
só com o seu consentimento; a lista não sai do PC) + funções e sites
do perfil. Você vê a **prévia editável** (desmarque o que não quiser,
com o motivo de cada atalho) e, ao aplicar, nasce uma **página nova**;
sua grade atual não é apagada e dá para desfazer.

**IA de verdade, um dia**: hoje nenhuma chamada externa é feita e
nenhuma chave é pedida ou guardada. O ponto de extensão está pronto no
código (`gerar_grade_questionario` em `servidor.py`): se um dia houver
uma chave de API (ex.: variável `OMN9_IA_API_KEY`), a IA recebe as
respostas (e a lista de programas, com consentimento) e devolve a
mesma estrutura de proposta — prévia editável e aplicação não mudam.

## Android: PWA hoje, .apk pronto para compilar

**PWA instalável (já funciona)**: abra o painel no Chrome do
celular/tablet e use **Adicionar à tela inicial / Instalar app**. O
Omn9 abre em **tela cheia**, com ícone próprio, casca em cache para
abrir rápido (a grade e as ações sempre vão à rede — nada executa de
cache) e **mantém a tela acesa** enquanto o painel está aberto
(Wake Lock, quando o navegador suporta).

**Descoberta automática do PC**: o servidor responde a um broadcast
UDP `OMN9-DESCOBRIR` na porta **8198** com o **nome amigável do PC**
(o nome do computador no Windows, ou o que você definir na variável
`OMN9_NOME_PC`) e o endereço atual. O nome do PC também aparece no
topo do painel ("Toque para executar em …"). Limite honesto: o
**navegador** não descobre sozinho (mDNS confiável não existe na
biblioteca padrão do Python entre sistemas); quem usa a descoberta é
o app Android abaixo. Se o IP mudar e você estiver no navegador,
reabra pelo endereço novo uma vez e reinstale o atalho.

**App Android nativo (`omn9-android/`)**: aplicativo de verdade, não
só o site. Ao abrir sem PC pareado, mostra a **tela nativa de
conexão** com três caminhos: **escanear o QR code** do PC com a
câmera, **buscar o PC na rede** (descoberta UDP, lista pelo nome) ou
**digitar o código** de 6 dígitos. O pareamento é feito pelo app e a
credencial fica guardada nele (`SharedPreferences`), então pareia uma
vez só. Depois disso abre o painel em tela cheia (tela acesa,
vibração ao tocar), vai direto a ele nas próximas aberturas e tem
botão discreto **Trocar PC**; se o PC não responder, volta para a
tela de conexão buscando na rede, sem tela de erro do WebView.

Para gerar o **.apk** sem instalar nada no PC, o workflow
`.github/workflows/build.yml` compila no **GitHub Actions** a cada push
na `main` (ou disparo manual): job Android gera o `.apk` release
assinado com chave de debug (distribuição direta, fora da loja — ver
os avisos abaixo) e job
Windows gera o `Omn9.exe` com PyInstaller — os dois saem como
**artifacts** da execução, prontos para baixar. É o fim do "gere em
casa". Alternativa local: abrir `omn9-android/` no **Android Studio**
e usar **Build → Build APK(s)**. Instalar o .apk pede permissão do
Android para instalar fora da loja; a PWA continua sendo a porta de
entrada de quem está chegando.

## Avisos do Play Protect e do SmartScreen (honesto)

Ao instalar o `.apk` fora da Play Store, o **Play Protect** pode
acusar o arquivo como nocivo/desconhecido, e ao abrir o `.exe` o
**SmartScreen** do Windows avisa que o editor é desconhecido. Isso
acontece porque nenhum dos dois tem a assinatura que as lojas
reconhecem: o `.apk` é assinado com **chave de debug** (gerada na
compilação, sem identidade verificada) e o `.exe` não tem
**certificado de assinatura de código**. Não quer dizer que o Omn9
faça algo escondido — o código é este repositório —, mas o sistema
não tem como saber disso sozinho, então ele avisa. Dá para instalar
assim mesmo (Play Protect: "Instalar assim mesmo"; SmartScreen:
"Mais informações" → "Executar assim mesmo"), por sua conta e risco,
como em qualquer programa fora das lojas.

**Não há jeito gratuito de fazer os avisos sumirem.** O caminho é:
publicar na **Play Store** (conta de desenvolvedor de **US$ 25** uma
única vez + assinatura própria do app, gerenciada pelo Google) e
assinar o `.exe` com um **certificado de assinatura de código**
(pago, anual; o aviso some depois que o programa ganha reputação, ou
de imediato com certificado EV, mais caro). Enquanto o Omn9 for
distribuído direto, os avisos fazem parte do pacote — e é melhor
avisá-los aqui do que fingir que não existem.

## Arquivos

- `Omn9.exe` — o programa (gerado pelo `build_exe.bat.txt`; ver acima).
- `build_exe.bat.txt` — gera o `Omn9.exe`; renomeie para `build_exe.bat`.
- `servidor.py` — o servidor (Python, sem dependências).
- `iniciar.bat.txt` — lançador de desenvolvimento; renomeie para `iniciar.bat`.
- `atalhos.json` — sua grade de atalhos (criado na primeira execução).
- `icons/` — ícones enviados por você (e os do VS Code/Chrome).
- `logo-omn9.webp` / `logo-omn9-transparente.png` — logo oficial.
- `omn9.ico` — ícone do programa, gerado a partir da logo.
- `icons/icon-192.png` / `icons/icon-512.png` — ícones do PWA instalável.
- `omn9-android/` — projeto do app Android (ver acima).
- `.github/workflows/build.yml` — compila .apk + .exe no GitHub Actions.
- `versao.json` — versão publicada, lida pela verificação de atualização.
- `.omn9-token` — token administrativo interno (gerado automaticamente; não compartilhe).
- `.omn9-aparelhos.json` — aparelhos pareados (só hashes; não compartilhe).
- `.omn9-historico.json` — histórico do desfazer (até 20 versões da grade).

## Acessibilidade e tema claro

Botões e cartões têm **rótulos para leitor de tela** (`aria-label`),
o **foco do teclado** é sempre visível, as **setas** movem o foco na
grade, **Enter/Espaço** abre o menu do atalho no editor, **Esc** fecha
menu e janela, e o **Tab** fica preso dentro da janela aberta. O botão
**☀/☾** no topo alterna **tema claro e escuro** (mesma identidade
azul bebê → violeta, contraste conferido nos dois); a escolha fica
guardada e, na primeira vez, segue o tema do sistema.

## Atualização

O painel pode avisar, discretamente, quando houver **versão nova**:
defina a variável `OMN9_URL_VERSAO` apontando para um JSON publicado
`{"versao": "1.1.0", "url": "https://…"}` (o `versao.json` deste repo
serve, via URL raw). Sem a variável, a verificação fica **desligada**.
Nada é baixado ou instalado sozinho — só aparece o aviso com link, e
"Agora não" silencia aquela versão.

## Segurança

Só aparelhos pareados (ou o próprio PC, ou quem tem o token
administrativo) leem a grade, executam ações e editam. O código de
pareamento expira em 5 minutos, tem limite de tentativas e aparece só
no PC; a credencial de cada aparelho é longa, aleatória e guardada no
servidor apenas como hash. Revogar um aparelho corta o acesso na hora.
Mesmo assim, use o Omn9 só na sua rede de casa: o tráfego é HTTP sem
criptografia, como todo painel local.

## Etapas do projeto

1. **Base**: servidor + editor de atalhos no navegador.
2. **`.exe` com bandeja e autostart, pareamento, reconexão, primeiro
   uso guiado, desfazer e exportar/importar (esta)**.
3. **Páginas/busca, colunas adaptáveis, PWA instalável + projeto
   Android com descoberta do PC, permissões por aparelho/modo família
   e grade ideal por questionário (esta)**.
4. **Boas-vindas do .exe com QR de pareamento, acessibilidade/tema
   claro, backup inteiro com ícones, desfazer persistente, ajuda
   "não achei o PC", aviso de versão nova e build .apk + .exe no
   GitHub Actions (esta)**.
5. Site de apresentação no GitHub com os downloads.
6. Doação voluntária "cafezinho" (o uso continua grátis).

## Ícone só o 9 e binários em base64

Onde não cabe o nome todo (bandeja do Windows, favicon, ícone do
`.exe`, ícone do app Android e PWA), o Omn9 usa só o **9 de
quadradinhos** da logo oficial, sobre fundo escuro arredondado
(squircle). A logo completa continua no cabeçalho do painel e nas
boas-vindas.

O repositório guarda só arquivos de texto: logo e ícones (PNG/ICO/
WEBP) vivem em `assets_b64/*.b64` e são restaurados por
`python restaurar_binarios.py` — o GitHub Actions roda isso antes de
compilar o `.apk` e o `.exe`. Num clone novo, rode o mesmo comando
antes de usar. Dados e segredos (`atalhos.json`, `.omn9-token` etc.)
continuam fora do repositório pelo `.gitignore`.
