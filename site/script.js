// Omn9 — site de apresentação
// Lê versoes.json e monta a seção "Versões".
// Para lançar uma versão nova: adicione uma entrada no topo de versoes.json
// (marcando "atual": true nela e false nas outras), publique a release no
// GitHub e rode gerar_docs.py para atualizar a pasta docs/ publicada.
(function () {
  "use strict";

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
