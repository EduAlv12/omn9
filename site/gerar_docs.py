#!/usr/bin/env python3
"""Gera a pasta docs/ publicada no GitHub Pages a partir de site/.

Cada página vira um HTML único com CSS, JS e imagens embutidos
(base64), para o GitHub Pages servir sem depender de arquivos
binários no repositório. Os links entre páginas continuam relativos
(index.html, como-funciona.html, ...) e os downloads apontam para
as releases do GitHub.

Uso:  python3 gerar_docs.py
"""
import base64
import pathlib
import re
import sys

SITE = pathlib.Path(__file__).resolve().parent
DOCS = SITE.parent / "docs"
PAGINAS = ["index.html", "como-funciona.html", "recursos.html",
           "versoes.html", "faq.html"]


def embutir_assets(html: str) -> str:
    for caminho in sorted((SITE / "assets").iterdir()):
        if caminho.suffix not in (".png", ".ico"):
            continue
        mime = "image/png" if caminho.suffix == ".png" else "image/x-icon"
        dados = base64.b64encode(caminho.read_bytes()).decode()
        html = html.replace(f"assets/{caminho.name}",
                            f"data:{mime};base64,{dados}")
    return html


def gerar(pagina: str, css: str, js: str, versoes: str) -> str:
    html = (SITE / pagina).read_text(encoding="utf-8")
    html = html.replace('<link rel="stylesheet" href="style.css">',
                        f"<style>\n{css}\n</style>")
    if '<script src="script.js" defer></script>' in html:
        embutido = (f"<script>window.OMN9_VERSOES = {versoes};</script>\n"
                    f"<script>\n{js}\n</script>")
        html = html.replace('<script src="script.js" defer></script>', embutido)
    html = embutir_assets(html)
    sobrou = re.findall(r'(?:href|src)="(assets/[^"]+|style\.css|script\.js)"', html)
    if sobrou:
        sys.exit(f"{pagina}: referências não embutidas: {sobrou}")
    return html


def main() -> None:
    css = (SITE / "style.css").read_text(encoding="utf-8")
    js = (SITE / "script.js").read_text(encoding="utf-8")
    versoes = (SITE / "versoes.json").read_text(encoding="utf-8").strip()
    DOCS.mkdir(exist_ok=True)
    for pagina in PAGINAS:
        destino = DOCS / pagina
        destino.write_text(gerar(pagina, css, js, versoes), encoding="utf-8")
        print(f"docs/{pagina}: {destino.stat().st_size} bytes")


if __name__ == "__main__":
    main()
