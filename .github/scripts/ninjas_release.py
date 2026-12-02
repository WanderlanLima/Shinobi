#!/usr/bin/env python3
"""
Gestão dos ninjas publicados nos releases do jogo, chamada pelo workflow "Gerenciar ninjas"
(disparado pela aba Release do Studio).

Canais:
  ninjas-dev  -> lido só pelo app Shinobi DEV
  ninjas      -> lido pelo app principal (e pelo DEV, para o que não estiver em teste)

Ações:
  promover <id>          copia o pacote de teste para produção (mesma versão) e o tira do teste
  remover  <id> <canal>  tira o ninja do catálogo do canal e apaga os arquivos dele

Ordem segura, igual ao Studio e ao Termux: arquivos novos -> manifesto -> limpeza dos antigos.
O jogo só lê o manifesto, então nunca aponta para um arquivo que ainda não existe.
Usa o gh CLI do runner, autenticado pelo GITHUB_TOKEN do workflow.
"""

import datetime as dt
import json
import subprocess
import sys
import tempfile
from pathlib import Path

DEV = "ninjas-dev"
PROD = "ninjas"
CANAIS = {"dev": DEV, "producao": PROD}
MANIFEST = "manifest.json"


class Falha(Exception):
    pass


def gh(*args: str, check: bool = True) -> subprocess.CompletedProcess:
    proc = subprocess.run(["gh", *args], capture_output=True, text=True)
    if check and proc.returncode != 0:
        raise Falha(f"gh {' '.join(args[:3])}: {(proc.stderr or proc.stdout).strip()[:400]}")
    return proc


def release_existe(tag: str) -> bool:
    return gh("release", "view", tag, "--json", "tagName", check=False).returncode == 0


def criar_release_producao() -> None:
    gh(
        "release", "create", PROD,
        "--title", "Ninjas do jogo",
        "--notes", "Catálogo de ninjas publicado pelo Studio. Os arquivos são baixados automaticamente pelo jogo.",
        "--latest=false",
    )


def nomes_assets(tag: str) -> set[str]:
    proc = gh("release", "view", tag, "--json", "assets")
    return {a["name"] for a in json.loads(proc.stdout).get("assets", [])}


def baixar(tag: str, nome: str, pasta: Path) -> Path:
    gh("release", "download", tag, "--pattern", nome, "--dir", str(pasta), "--clobber")
    caminho = pasta / nome
    if not caminho.exists():
        raise Falha(f"{nome} não foi baixado de {tag}.")
    return caminho


def ler_manifesto(tag: str, pasta: Path) -> dict:
    vazio = {"schemaVersion": 1, "generatedAt": "", "ninjas": []}
    if not release_existe(tag) or MANIFEST not in nomes_assets(tag):
        return vazio
    destino = pasta / tag
    destino.mkdir(parents=True, exist_ok=True)
    dados = json.loads(baixar(tag, MANIFEST, destino).read_text(encoding="utf-8"))
    dados.setdefault("ninjas", [])
    return dados


def gravar_manifesto(tag: str, manifesto: dict, pasta: Path) -> None:
    agora = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    manifesto["generatedAt"] = agora
    manifesto["ninjas"] = sorted(manifesto["ninjas"], key=lambda n: n["id"])
    destino = pasta / f"saida_{tag}"
    destino.mkdir(parents=True, exist_ok=True)
    caminho = destino / MANIFEST
    caminho.write_text(json.dumps(manifesto, ensure_ascii=False, indent=2), encoding="utf-8")
    gh("release", "upload", tag, str(caminho), "--clobber")


def apagar(tag: str, nomes: list[str | None]) -> None:
    existentes = nomes_assets(tag)
    for nome in nomes:
        if nome and nome in existentes:
            gh("release", "delete-asset", tag, nome, "--yes")


def entrada(manifesto: dict, ninja_id: str) -> dict | None:
    return next((n for n in manifesto["ninjas"] if n.get("id") == ninja_id), None)


def promover(ninja_id: str, pasta: Path) -> None:
    dev = ler_manifesto(DEV, pasta)
    item = entrada(dev, ninja_id)
    if not item:
        raise Falha(f"{ninja_id} não está no canal de teste ({DEV}).")
    if not release_existe(PROD):
        criar_release_producao()
    prod = ler_manifesto(PROD, pasta)
    anterior = entrada(prod, ninja_id)
    if anterior and int(anterior.get("version", 0)) > int(item.get("version", 0)):
        raise Falha(
            f"produção já tem a versão {anterior['version']} de {ninja_id}, mais nova que a "
            f"de teste ({item['version']}). Publique de novo em teste antes de promover."
        )

    print(f"Promovendo {item.get('name', ninja_id)} versão {item['version']} para produção")
    arquivos = pasta / "pacote"
    arquivos.mkdir(parents=True, exist_ok=True)
    enviados = [item["file"]] + ([item["thumb"]] if item.get("thumb") else [])
    for nome in enviados:
        print(f"  copiando {nome}")
        gh("release", "upload", PROD, str(baixar(DEV, nome, arquivos)), "--clobber")

    novo = dict(item)
    novo["updatedAt"] = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    prod["ninjas"] = [n for n in prod["ninjas"] if n.get("id") != ninja_id] + [novo]
    gravar_manifesto(PROD, prod, pasta)
    print("  catálogo de produção atualizado")

    if anterior:
        apagar(PROD, [n for n in (anterior.get("file"), anterior.get("thumb")) if n not in enviados])

    # Fora do teste: o Shinobi DEV passa a usar o mesmo pacote que está em produção.
    dev["ninjas"] = [n for n in dev["ninjas"] if n.get("id") != ninja_id]
    gravar_manifesto(DEV, dev, pasta)
    apagar(DEV, enviados)
    print("  removido do canal de teste")


def remover(ninja_id: str, canal: str, pasta: Path) -> None:
    tag = CANAIS.get(canal)
    if not tag:
        raise Falha(f"canal inválido: {canal}")
    manifesto = ler_manifesto(tag, pasta)
    item = entrada(manifesto, ninja_id)
    if not item:
        raise Falha(f"{ninja_id} não está em {tag}.")
    print(f"Removendo {item.get('name', ninja_id)} de {tag}")
    manifesto["ninjas"] = [n for n in manifesto["ninjas"] if n.get("id") != ninja_id]
    gravar_manifesto(tag, manifesto, pasta)
    apagar(tag, [item.get("file"), item.get("thumb")])


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print("uso: ninjas_release.py promover <id> | remover <id> <dev|producao>")
        return 2
    acao, ninja_id = argv[0], argv[1].strip()
    try:
        with tempfile.TemporaryDirectory() as tmp:
            if acao == "promover":
                promover(ninja_id, Path(tmp))
            elif acao == "remover" and len(argv) >= 3:
                remover(ninja_id, argv[2], Path(tmp))
            else:
                raise Falha(f"ação inválida: {' '.join(argv)}")
        print("Concluído.")
        return 0
    except Falha as err:
        print(f"::error::{err}")
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
