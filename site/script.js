// Omn9 — site de apresentação
//
// 1) "Marés do dia": o site acompanha a hora LOCAL do visitante como uma
//    paisagem viva — céu, sol/lua em arco, nível do mar, reflexo na areia,
//    paleta e saudação mudam por faixa do dia:
//      madrugada 0–5 · manhã 5–12 · tarde 12–17 · entardecer 17–20 · noite 20–24
//    Sem JS, o HTML já nasce na maré da tarde (areia quente, tema padrão).
//    A função mareDaHora é pura e fica exposta em window.Omn9Mare (e em
//    module.exports, para teste em node: require("./script.js")).
//
// 2) Seção "Versões": lê versoes.json (ou window.OMN9_VERSOES, embutido
//    pelo gerar_docs.py) e monta a lista. Para lançar uma versão nova:
//    adicione uma entrada no topo de versoes.json (marcando "atual": true
//    nela e false nas outras), publique a release no GitHub e rode
//    gerar_docs.py para atualizar a pasta docs/ publicada.
(function () {
  "use strict";

  /* ---------------- Marés do dia: parte pura (testável) ---------------- */

  var FAIXAS = [
    { id: "madrugada", inicio: 0, fim: 5, rotulo: "maré da madrugada",
      saudacao: "Madrugada tranquila — o mar dorme, e o seu painel continua acordado com você.",
      tema: "#16242f" },
    { id: "manha", inicio: 5, fim: 12, rotulo: "maré da manhã",
      saudacao: "Bom dia — areia fresca, luz nova e o PC a um toque de distância.",
      tema: "#f6e3c2" },
    { id: "tarde", inicio: 12, fim: 17, rotulo: "maré da tarde",
      saudacao: "Boa tarde — sol alto sobre a areia quente, tudo à mão no seu painel.",
      tema: "#f3e7d3" },
    { id: "entardecer", inicio: 17, fim: 20, rotulo: "maré do entardecer",
      saudacao: "O dia se despede em coral e âmbar — e o seu painel segue por perto.",
      tema: "#f2c49b" },
    { id: "noite", inicio: 20, fim: 24, rotulo: "maré da noite",
      saudacao: "Boa noite — maré baixa sob a lua, luz baixa e o PC sob o seu toque.",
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
    artigo.className = "versao";

    var cabecalho = document.createElement("div");
    cabecalho.className = "versao-cabecalho";
    cabecalho.appendChild(texto("h3", "", "Versão " + v.versao));
    if (v.data) cabecalho.appendChild(texto("span", "versao-data", v.data));
    cabecalho.appendChild(
      texto("span", v.atual ? "selo" : "selo selo-anterior",
            v.atual ? "Versão atual" : "Anterior")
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
        botoes.appendChild(botaoDownload("Windows (.exe) — " + v.versao, v.downloads.windows));
      }
      if (v.downloads.android) {
        botoes.appendChild(botaoDownload("Android (.apk) — " + v.versao, v.downloads.android));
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
      versoes.forEach(function (v) {
        lista.appendChild(montarVersao(v));
      });
    })
    .catch(function () {
      lista.textContent = "";
      var aviso = texto("p", "versoes-erro",
        "Não foi possível carregar a lista de versões agora. " +
        "A versão mais recente está na página inicial, no botão Baixar.");
      lista.appendChild(aviso);
    });
})();
