// Omn9 — site de apresentação
//
// 1) "Marés do dia": o site acompanha a hora LOCAL do visitante como uma
//    paisagem viva — céu, sol/lua em arco, nível do mar, reflexo na areia,
//    paleta e saudação mudam por faixa do dia:
//      madrugada 0–5 · manhã 5–12 · tarde 12–17 · entardecer 17–20 · noite 20–24
//    Um script inline no <head> de cada página já põe a maré da hora
//    local antes da primeira pintura (sem flash claro à noite); este
//    arquivo mantém os mesmos valores e atualiza a cada minuto. Sem
//    JS, o HTML nasce na maré da tarde (areia quente, tema padrão).
//    A função mareDaHora é pura e fica exposta em window.Omn9Mare (e em
//    module.exports, para teste em node: require("./script.js")).
//
// 2) Seção "Versões": lê versoes.json (ou window.OMN9_VERSOES, embutido
//    pelo gerar_docs.py) e monta a lista — a atual em destaque ("use
//    esta") e as anteriores recolhidas num <details>. Para lançar uma versão nova:
//    adicione uma entrada no topo de versoes.json (marcando "atual": true
//    nela e false nas outras), publique a release no GitHub e rode
//    gerar_docs.py para atualizar a pasta docs/ publicada.
(function () {
  "use strict";

  /* ---------------- Marés do dia: parte pura (testável) ---------------- */

  var FAIXAS = [
    { id: "madrugada", inicio: 0, fim: 5, rotulo: "maré da madrugada",
      saudacao: "Madrugada tranquila — maré baixa, painel acordado.",
      tema: "#16242f" },
    { id: "manha", inicio: 5, fim: 12, rotulo: "maré da manhã",
      saudacao: "Bom dia — areia fresca e o PC a um toque.",
      tema: "#f6e3c2" },
    { id: "tarde", inicio: 12, fim: 17, rotulo: "maré da tarde",
      saudacao: "Boa tarde — sol alto sobre a areia quente.",
      tema: "#f3e7d3" },
    { id: "entardecer", inicio: 17, fim: 20, rotulo: "maré do entardecer",
      saudacao: "Entardecer em coral e âmbar — painel por perto.",
      tema: "#f2c49b" },
    { id: "noite", inicio: 20, fim: 24, rotulo: "maré da noite",
      saudacao: "Boa noite — maré baixa sob a lua, PC a um toque.",
      tema: "#1b2b33" }
  ];

  // Aceita uma hora (0–23, pode ser fracionária: 15.7 = 15h42) ou um Date.
  // Devolve a faixa correspondente: {id, inicio, fim, rotulo, saudacao, tema}.
  function mareDaHora(hora) {
    var h = hora instanceof Date
      ? hora.getHours() + hora.getMinutes() / 60 + hora.getSeconds() / 3600
      : Number(hora);
    if (!isFinite(h)) h = 15; // entrada inválida: cai na tarde, tema padrão
    h = ((h % 24) + 24) % 24;
    for (var i = 0; i < FAIXAS.length; i++) {
      if (h >= FAIXAS[i].inicio && h < FAIXAS[i].fim) return FAIXAS[i];
    }
    return FAIXAS[2];
  }

  // Posição do astro (sol de dia, lua à noite) em % da cena: nasce a leste
  // (esquerda), sobe em arco e se põe a oeste (direita), conforme a hora
  // exata — não só a faixa. Devolve {tipo: "sol"|"lua", x, y} com y medido
  // a partir do topo da cena (menor = mais alto no céu).
  function posicaoAstro(hora) {
    var h = hora instanceof Date
      ? hora.getHours() + hora.getMinutes() / 60
      : ((Number(hora) % 24) + 24) % 24;
    var progresso, tipo;
    if (h >= 5 && h < 20) {           // sol: das 5h às 20h cruza o céu
      tipo = "sol";
      progresso = (h - 5) / 15;
    } else {                          // lua: das 20h às 5h
      tipo = "lua";
      progresso = ((h + 24 - 20) % 24) / 9;
    }
    return {
      tipo: tipo,
      x: 7 + progresso * 86,
      y: 58 - Math.sin(Math.PI * progresso) * 44
    };
  }

  // Nível da maré (0 = bem baixa, 1 = bem alta), subindo e descendo em
  // ciclo de ~12h25, como uma maré de verdade. Serve para a linha do mar
  // e da espuma avançarem e recuarem sobre a areia ao longo do dia.
  function nivelMare(hora) {
    var h = hora instanceof Date
      ? hora.getHours() + hora.getMinutes() / 60
      : ((Number(hora) % 24) + 24) % 24;
    return 0.5 + 0.5 * Math.sin(((h - 3) / 12.42) * Math.PI * 2);
  }

  var api = {
    FAIXAS: FAIXAS,
    mareDaHora: mareDaHora,
    posicaoAstro: posicaoAstro,
    nivelMare: nivelMare
  };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  if (typeof window !== "undefined") window.Omn9Mare = api;
  if (typeof document === "undefined") return; // node (teste): só a parte pura

  /* ---------------- Marés do dia: aplicar na página ---------------- */

  var raiz = document.documentElement;

  function doisDigitos(n) { return (n < 10 ? "0" : "") + n; }

  function aplicarMare(agora) {
    var faixa = mareDaHora(agora);
    var horaDecimal = agora.getHours() + agora.getMinutes() / 60;
    var astro = posicaoAstro(horaDecimal);

    raiz.setAttribute("data-mare", faixa.id);
    raiz.style.setProperty("--astro-x", astro.x.toFixed(2) + "%");
    raiz.style.setProperty("--astro-y", astro.y.toFixed(2) + "%");
    raiz.style.setProperty("--nivel-mare", nivelMare(horaDecimal).toFixed(3));

    var meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute("content", faixa.tema);

    var relogio = doisDigitos(agora.getHours()) + ":" + doisDigitos(agora.getMinutes());
    document.querySelectorAll("[data-mare-atual]").forEach(function (el) {
      el.textContent = faixa.rotulo + " · " + relogio;
    });
    document.querySelectorAll("[data-saudacao]").forEach(function (el) {
      el.textContent = faixa.saudacao;
    });
  }

  function agendarProxima() {
    // Acorda na virada do minuto: o relógio da maré, o astro e o nível do
    // mar acompanham a hora, e a faixa troca sozinha ao virar (5h, 12h,
    // 17h, 20h, 0h) — a transição suave fica por conta do CSS, que também
    // respeita prefers-reduced-motion.
    var agora = new Date();
    var ms = (60 - agora.getSeconds()) * 1000 - agora.getMilliseconds() + 50;
    setTimeout(function () {
      aplicarMare(new Date());
      agendarProxima();
    }, ms);
  }

  aplicarMare(new Date());
  agendarProxima();

  // Menu de uma linha com rolagem horizontal (celular): deixa o link da
  // página atual visível, sem rolar a página junto.
  var menu = document.querySelector(".menu");
  var ativo = menu && menu.querySelector("a.ativo");
  if (menu && ativo && menu.scrollWidth > menu.clientWidth) {
    menu.scrollLeft = Math.max(0, ativo.offsetLeft - (menu.clientWidth - ativo.offsetWidth) / 2);
  }
  document.addEventListener("visibilitychange", function () {
    if (!document.hidden) aplicarMare(new Date());
  });

  /* ---------------- Seção "Versões" ---------------- */

  var lista = document.getElementById("lista-versoes");
  if (!lista) return;

  function texto(tag, classe, conteudo) {
    var el = document.createElement(tag);
    if (classe) el.className = classe;
    el.textContent = conteudo;
    return el;
  }

  function botaoDownload(rotulo, href) {
    var a = document.createElement("a");
    a.className = "botao botao-secundario";
    a.href = href;
    a.setAttribute("download", "");
    a.textContent = rotulo;
    return a;
  }

  function montarVersao(v) {
    var artigo = document.createElement("article");
    artigo.className = v.atual ? "versao versao-atual" : "versao";

    var cabecalho = document.createElement("div");
    cabecalho.className = "versao-cabecalho";
    cabecalho.appendChild(texto("h3", "", "Versão " + v.versao));
    if (v.data) cabecalho.appendChild(texto("span", "versao-data", v.data));
    cabecalho.appendChild(
      texto("span", v.atual ? "selo" : "selo selo-anterior",
            v.atual ? "Versão atual — use esta" : "Anterior")
    );
    artigo.appendChild(cabecalho);

    if (Array.isArray(v.novidades) && v.novidades.length) {
      var ul = document.createElement("ul");
      v.novidades.forEach(function (item) {
        ul.appendChild(texto("li", "", item));
      });
      artigo.appendChild(ul);
    }

    if (v.downloads && (v.downloads.windows || v.downloads.android)) {
      var botoes = document.createElement("div");
      botoes.className = "versao-botoes";
      if (v.downloads.windows) {
        botoes.appendChild(botaoDownload(
          "1 · Windows (.exe) — " + v.versao + (v.atual ? " · cerca de 12 MB" : ""),
          v.downloads.windows));
      }
      if (v.downloads.android) {
        botoes.appendChild(botaoDownload(
          "2 · Android (APK) — " + v.versao + (v.atual ? " · cerca de 2 MB" : ""),
          v.downloads.android));
      }
      artigo.appendChild(botoes);
    }

    return artigo;
  }

  var fonte = window.OMN9_VERSOES
    ? Promise.resolve(window.OMN9_VERSOES)
    : fetch("versoes.json").then(function (resposta) {
        if (!resposta.ok) throw new Error("HTTP " + resposta.status);
        return resposta.json();
      });

  fonte
    .then(function (versoes) {
      lista.textContent = "";
      var atual = versoes.filter(function (v) { return v.atual; })[0] || versoes[0];
      var anteriores = versoes.filter(function (v) { return v !== atual; });
      if (atual) lista.appendChild(montarVersao(atual));
      if (anteriores.length) {
        var recolhidas = document.createElement("details");
        recolhidas.className = "versoes-anteriores";
        var resumo = document.createElement("summary");
        resumo.textContent = "Versões anteriores (" +
          anteriores[anteriores.length - 1].versao + " a " + anteriores[0].versao +
          ") — só baixe se precisar voltar";
        recolhidas.appendChild(resumo);
        var grade = document.createElement("div");
        grade.className = "versoes";
        anteriores.forEach(function (v) { grade.appendChild(montarVersao(v)); });
        recolhidas.appendChild(grade);
        lista.appendChild(recolhidas);
      }
    })
    .catch(function () {
      lista.textContent = "";
      var aviso = texto("p", "versoes-erro",
        "Não foi possível carregar a lista de versões agora. " +
        "A versão mais recente está na página inicial, no botão Baixar.");
      lista.appendChild(aviso);
    });
})();
