#!/usr/bin/env python3
"""Restaura os binarios (logo, icones) a partir de assets_b64/*.b64.

O repositorio guarda so texto: PNG/ICO/WEBP vivem em base64 em
assets_b64/ e este script os recria antes de compilar (.apk/.exe no
GitHub Actions) ou rodar localmente num clone novo. Idempotente.
"""
import base64
import hashlib
import json
import pathlib
import sys

RAIZ = pathlib.Path(__file__).resolve().parent
PASTA = RAIZ / "assets_b64"


def main() -> int:
    manifest = json.loads((PASTA / "manifest.json").read_text(encoding="utf-8"))
    for rel, esperado in sorted(manifest.items()):
        fonte = PASTA / (rel.replace("/", "__") + ".b64")
        dados = base64.b64decode(fonte.read_text(encoding="utf-8"))
        obtido = hashlib.sha256(dados).hexdigest()
        if obtido != esperado:
            print(f"ERRO: hash nao confere para {rel}", file=sys.stderr)
            return 1
        destino = RAIZ / rel
        destino.parent.mkdir(parents=True, exist_ok=True)
        if not destino.exists() or destino.read_bytes() != dados:
            destino.write_bytes(dados)
            print(f"restaurado: {rel}")
    print(f"OK: {len(manifest)} binarios conferidos.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
