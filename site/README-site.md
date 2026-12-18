# Site do Omn9

Site de apresentação publicado em https://edualv12.github.io/omn9/
(GitHub Pages servindo a pasta `docs/` da branch `main`).

Identidade atual: **Maré baixa** (desde a v1.5) — areia quente,
tinta marrom, verde-água, coral, âmbar e vidro do mar, com
teclas-pedra orgânicas. Desde a v1.6 o site vive as **marés do dia**:
acompanha a hora local do visitante como uma paisagem viva (céu,
sol/lua em arco, mar subindo e descendo, espuma, reflexo na areia,
paleta e saudação) nas faixas madrugada 0–5, manhã 5–12, tarde 12–17,
entardecer 17–20 e noite 20–24. Um script inline no `<head>` de cada
página põe `data-mare` (e astro/mar/theme-color) da hora local antes
da primeira pintura, para não piscar claro ao navegar à noite; o
`script.js` (incluído nas 5 páginas) mantém os mesmos valores e
atualiza a cada minuto. Sem JS, o padrão é a maré da tarde. Desde a
v1.7 a página de versões mostra a atual em destaque ("use esta") e
recolhe as anteriores num `<details>`. Desde a v1.9 há também
**temas fixos** além das marés: o seletor no topo de cada página
(`[data-tema-seletor]`) oferece Automático (padrão — as marés do
dia mandam), Maré baixa, Maré da noite, Areia & vidro e Cerâmica ·
pôr do sol. A escolha persiste em `localStorage` (`omn9-tema`,
removido ao voltar ao Automático); o script inline do `<head>` põe
`data-tema` e o `theme-color` do tema antes da pintura. Cada tema
fixo (`:root[data-tema="..."]`, no fim do `style.css`) redefine a
paleta inteira, vencendo qualquer `data-mare` com o mesmo contraste
AA; com tema fixo, astro, nível do mar e saudação seguem a hora e
o selo passa a dizer o tema escolhido. `TEMAS`/`temaPorId` são
puros e testáveis como `mareDaHora`. A função pura `mareDaHora`
(mais `posicaoAstro` e `nivelMare`) fica em `window.Omn9Mare` e em
`module.exports`, testável com `node -e 'require("./site/script.js")'`.
`assets/logo-omn9.png` é a logo transparente (tinta marrom), exibida
sobre uma concha clara para continuar legível nas marés escuras.

## Estrutura

- `site/` — fonte editável: 5 páginas (`index.html`, `como-funciona.html`,
  `recursos.html`, `versoes.html`, `faq.html`), `style.css`, `script.js`,
  `versoes.json` e `assets/` (logo e ícones).
- `docs/` — versão publicada, gerada: cada página é um HTML único com
  CSS, JS e imagens embutidos. Não edite `docs/` na mão.

## Como atualizar

1. Edite as páginas/`style.css` em `site/`.
2. Rode `python3 site/gerar_docs.py` (regenera `docs/` inteiro).
3. Suba `site/` e `docs/` para o GitHub; o Pages atualiza sozinho.

## Como lançar uma versão nova

1. Compile e publique a release no GitHub (tag `vX.Y`, com
   `Omn9-Instalador.exe`, `Omn9.exe` portátil e `Omn9.apk`
   anexados). Em `versoes.json`, `downloads.windows` é o
   instalador, `downloads.windowsPortatil` o portátil (o
   `script.js` monta o botão dele quando presente) e
   `downloads.android` o APK.
2. Adicione a entrada no topo de `site/versoes.json` (`"atual": true`
   nela, `false` nas outras), com os links de download da release.
3. Atualize os botões de download das páginas para a nova versão.
4. Rode `python3 site/gerar_docs.py` e suba tudo.

## Tokens visuais — site e aplicativos, uma identidade só

Quem sai do site e abre o painel/Android/janela Windows deve
reconhecer o mesmo lugar. Espelhem estes tokens exatos (fonte:
`style.css`); a prévia do painel no site já usa esta linguagem.

### Paleta por maré do dia

| Token | Madrugada 0–5 | Manhã 5–12 | Tarde 12–17 | Entardecer 17–20 | Noite 20–24 |
|---|---|---|---|---|---|
| `--ceu-1` | `#0d1a26` | `#bfe3d4` | `#9fd0bd` | `#7d7fa8` | `#0f2230` |
| `--ceu-2` | `#1a2f3d` | `#fdf0d8` | `#f3e7d3` | `#e58a6e` | `#1b3542` |
| `--ceu-3` | `#33565a` | `#ffd9ae` | `#f7d9a8` | `#f7b267` | `#2c4f4c` |
| `--mar-1` | `#173f47` | `#57a68d` | `#3f8f7d` | `#2e6b6b` | `#1d4a4e` |
| `--mar-2` | `#0f2c36` | `#2f7a66` | `#256354` | `#1f4a52` | `#12333d` |
| `--areia-cena` | `#41342a` | `#f0dcb4` | `#e8d2a8` | `#d9a877` | `#4a3b2c` |
| `--areia-cena-2` | `#2f261e` | `#e2c48e` | `#d9ba82` | `#b97f52` | `#382c20` |
| `--painel` | `#1f2e36` | `#fffcf4` | `#fffaf0` | `#fff3e2` | `#26343a` |
| `--painel-2` | `#273943` | `#f9efdb` | `#f6ead2` | `#fbe3c8` | `#2f4046` |
| `--previa-1` | `#2a3d42` | `#f8efdb` | `#f8efdb` | `#fbe3c8` | `#31454a` |
| `--previa-2` | `#1d2f33` | `#e8d5b2` | `#e8d5b2` | `#eec39a` | `#22363c` |
| `--tinta` | `#eee3cf` | `#3d2f24` | `#3d2f24` | `#402a1e` | `#f3e7d3` |
| `--tinta-suave` | `#e0d2b6` | `#4f3d2c` | `#4f3d2c` | `#573a26` | `#e6d9bf` |
| `--topo` | `#16242f` | `#fdf3df` | `#f9f1de` | `#fbe8d2` | `#1b2b33` |
| `--link` | `#9fd8c2` | `#1f5747` | `#1f5747` | `#17594c` | `#9fd8c2` |
| `--quente` | `#f0a58a` | `#a84a2c` | `#a84a2c` | `#9c3f20` | `#f0a58a` |
| `--ambar-texto` | `#eec27f` | `#7d5518` | `#7d5518` | `#7a4d10` | `#eec27f` |
| `--chamada-1` | `#102e33` | `#234f43` | `#234f43` | `#1d4a52` | `#14343a` |
| `--chamada-2` | `#173f47` | `#2f6f5e` | `#2f6f5e` | `#2e6b6b` | `#1d4a4e` |
| `--sol-cor` | `#f2b04e` | `#f7c46a` | `#f2b04e` | `#ff9a52` | `#f2b04e` |

- Faixas pela hora local: madrugada 0–5, manhã 5–12, tarde 12–17,
  entardecer 17–20, noite 20–24. `theme-color` por faixa:
  madrugada `#16242f`, manhã `#f6e3c2`, tarde `#f3e7d3`,
  entardecer `#f2c49b`, noite `#1b2b33`.
- Regra de contraste (vale para os apps): **folha/cartão sempre
  opaco** (`--painel`/`--painel-2`) atrás de qualquer texto ou
  ícone; a paisagem aparece só nas margens. Texto primário
  `--tinta`, secundário `--tinta-suave`, links `--link`, hover
  `--quente` — todos ≥ 4,5:1 (AA) sobre as folhas em toda maré.
  Ícone sempre sobre placa sólida `#fffaf0`.

### Paisagem viva (fundo, nunca atrás de texto)

- Céu: degradê vertical `--ceu-1 → --ceu-2` (52%) `→ --ceu-3`
  (70%), com brilho radial `--brilho-ceu` centrado no astro.
- Astro em arco pela hora exata: sol das 5h às 20h (círculo
  `--sol-cor` com halo), lua crescente `#f3e7d3` das 20h às 5h;
  x de 7% a 93%, y = 58% − sen(π·progresso)·44%. Estrelas só
  madrugada/noite. Reflexo do astro em coluna sobre mar e areia.
- Mar: faixa `--mar-1 → --mar-2` com crista ondulada e espuma
  `rgba(255,250,240,.9)`; nível sobe/desce em ciclo de ~12h25
  (`0,5 + 0,5·sen((hora−3)/12,42·2π)`), linha d'água entre
  6vh e 13vh da base. Areia: `--areia-cena → --areia-cena-2`,
  topo levemente curvo (elipse).

### Tipografia

- Pilha: `"Segoe UI Rounded","Nunito","Quicksand",system-ui,
  -apple-system,"Segoe UI",Roboto,"Helvetica Neue",Arial,sans-serif`.
- Base 16,5px/1,55; títulos peso 800, entrelinha 1,07–1,15,
  `letter-spacing` −0,02em; H1 `clamp(1.9rem,4.6vw,2.95rem)`;
  secundário 0,92–0,95rem; selos 0,8–0,88rem peso 700–800,
  maiúsculas com `letter-spacing` 0,03–0,06em nos selos de versão.

### Formas

- Folha de conteúdo: raios assimétricos grandes
  (`22px 84px 28px 96px` no hero, `20px 76px 26px 92px` nas
  estações), borda 1px `rgba` da tinta a 16–18%, sombra
  `0 24px 50px` quente translúcida, rotação leve (−0,7° a 1,3°).
- Cartão: `24px 28px 22px 30px` (alternando o espelho), sólido
  `--painel`/`--painel-2` alternados; pedrinha-marcador em
  degradê `--sol-cor → --quente` com borda `--painel`.
- Tecla do painel (pedra lisa sobre areia molhada, v1.9 — a mesma
  materialidade do programa): raios orgânicos por posição (ex.
  `46% 54% 52% 48% / 30% 34% 32% 36%`), fundo em camadas — brilho
  radial no topo, clarão do material embaixo e degradê da cor do
  atalho misturada a areia clara (20%→42%→50% sobre
  `#fffaf0`/`#f0dfc0`/`#e6cf9f`) — borda da cor escurecida, peso
  por sombras internas (luz no topo curvo, espessura embaixo) e
  externas (contato `0 2px 3px` + projetada `0 15px 23px -8px`),
  lustro de pedra molhada (`::before`) e sombra de contato na
  areia (`::after`, elipse escura sob a pedra). Materiais por
  classe: `.pedra-vidro` (vidro do mar translúcido, lustro forte),
  `.pedra-ambar` (clarão quente) e `.pedra-coral` (fosca, lustro
  fraco). Respiro: grade com `gap:1.15rem .95rem`, pedra com
  `min-height:7.4rem`. Ícone sobre placa sólida em degradê
  `#ffffff→#fff6e3` de raios `58% 42% 55% 45% / 48% 55% 45% 52%`,
  nome `#33261a` peso 800 com brilho claro embaixo. A prévia é
  areia molhada: grãos sutis e faixa inferior mais escura. Cores
  de atalho de exemplo: verde-água `#2e6b5a`, âmbar `#9a6a24`,
  coral `#b3502f`, areia `#7a5c2e`, terracota `#a34d33`, vidro do
  mar `#35705f`, âmbar escuro `#8a5f1d`, ardósia `#4a5d54`.
- Temas fixos (v1.9): Maré baixa = paleta da tarde; Maré da noite
  = paleta da noite; Areia & vidro (painel `#fbfdf6`/`#eaf3e4`,
  tinta `#26362c`, link `#14604e`, chamada `#14453c→#1e6a58`,
  `theme-color #eef6ec`); Cerâmica · pôr do sol (painel
  `#fdf3e6`/`#f7e0c6`, tinta `#42281a`, link `#17594c`, quente
  `#9c3f20`, chamada `#6e3418→#8c4a24`, `theme-color #fbe7d2`).
  Paletas completas no fim do `style.css`; a regra de contraste
  AA acima vale igual em tema fixo e em qualquer maré.
- Botão primário (mar): degradê 140° `--chamada-1 → --chamada-2`,
  texto `#fdf6e7` peso 800, raios `26px 30px 24px 32px`, brilho
  interno superior. Secundário (coral): degradê 150°
  `#f6cdbb → #eda184`, texto `#5c2c18`, raios espelhados.
  Botão de baixar tem 2ª linha (tamanho/requisito) 0,8rem peso 700.
- Placa numerada (passo/estação): círculo orgânico
  `58% 42% 55% 45% / 48% 55% 45% 52%`, degradê
  `--sol-cor → #e58a6e`, número `#4a2c14` peso 800.
- Selo de maré: pílula sólida `--painel` com ponto
  `--ambar-texto` (anel `--painel-2`), texto
  "maré da manhã · 09:41 · o visual muda com a hora do dia",
  0,84rem peso 700 `--tinta-suave`, raios `999px 999px 999px 8px`.
  É o mesmo selo da prévia do painel e deve ser o do app.
- Logo sempre sobre concha clara `#f9f1de` (legível em toda maré).
- Movimento: só `transform`/`opacity`, transições de paleta de
  1,8s ao virar a faixa; `prefers-reduced-motion` desliga tudo.
