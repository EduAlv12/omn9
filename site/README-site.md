# Site do Omn9

Site de apresentação publicado em https://edualv12.github.io/omn9/
(GitHub Pages servindo a pasta `docs/` da branch `main`).

Identidade atual: **Maré baixa** (desde a v1.5) — areia quente,
tinta marrom, verde-água, coral, âmbar e vidro do mar, com
teclas-pedra orgânicas. Desde a v1.6 o site vive as **marés do dia**:
acompanha a hora local do visitante como uma paisagem viva (céu,
sol/lua em arco, mar subindo e descendo, espuma, reflexo na areia,
paleta e saudação) nas faixas madrugada 0–5, manhã 5–12, tarde 12–17,
entardecer 17–20 e noite 20–24. O `script.js` (incluído nas 5
páginas) põe `data-mare` no `<html>` e atualiza a cada minuto;
sem JS, o padrão é a maré da tarde. A função pura `mareDaHora`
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

1. Compile e publique a release no GitHub (tag `vX.Y`, com `Omn9.exe`
   e `Omn9.apk` anexados).
2. Adicione a entrada no topo de `site/versoes.json` (`"atual": true`
   nela, `false` nas outras), com os links de download da release.
3. Atualize os botões de download das páginas para a nova versão.
4. Rode `python3 site/gerar_docs.py` e suba tudo.
