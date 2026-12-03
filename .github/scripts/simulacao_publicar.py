#!/usr/bin/env python3
"""Publica o resultado de uma simulação do Studio na branch "simulacoes".

Uso: simulacao_publicar.py <pedido> <resultado.json>
Grava resultados/<pedido>.json e mantém só os 30 resultados mais novos.
"""
from __future__ import annotations

import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

BRANCH = "simulacoes"


def git(*args: str, cwd: Path, check: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run(["git", *args], cwd=cwd, check=check, capture_output=True, text=True)


def main() -> int:
    pedido, origem = sys.argv[1], Path(sys.argv[2])
    if not re.fullmatch(r"[0-9]{10,16}-[a-z0-9]{4,12}", pedido):
        print(f"pedido inválido: {pedido!r}")
        return 1
    dados = json.loads(origem.read_text(encoding="utf-8"))
    repo = Path.cwd()
    url = git("remote", "get-url", "origin", cwd=repo).stdout.strip()
    pasta = Path(tempfile.mkdtemp())
    existe = git("ls-remote", "--exit-code", "--heads", "origin", BRANCH, cwd=repo, check=False).returncode == 0
    if existe:
        git("clone", "--depth", "1", "--branch", BRANCH, url, str(pasta), cwd=repo)
    else:
        git("init", "-q", "-b", BRANCH, str(pasta), cwd=repo)
        git("remote", "add", "origin", url, cwd=pasta)
    # mesma autenticação do checkout
    extra = git("config", "--get-regexp", r"^http\..*\.extraheader$", cwd=repo, check=False).stdout.strip()
    if extra:
        chave, valor = extra.split(" ", 1)
        git("config", chave, valor, cwd=pasta)
    git("config", "user.name", "github-actions[bot]", cwd=pasta)
    git("config", "user.email", "41898299+github-actions[bot]@users.noreply.github.com", cwd=pasta)

    res = pasta / "resultados"
    res.mkdir(exist_ok=True)
    (res / f"{pedido}.json").write_text(json.dumps(dados, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    antigos = sorted(res.glob("*.json"), key=lambda p: int(p.stem.split("-")[0]), reverse=True)[30:]
    for p in antigos:
        p.unlink()
    leia = pasta / "LEIA-ME.md"
    if not leia.exists():
        leia.write_text("Resultados das simulações pedidas pelo Studio (aba Equilíbrio). Gerado automaticamente.\n", encoding="utf-8")
    git("add", "-A", cwd=pasta)
    git("commit", "-q", "-m", f"Simulação {pedido}", cwd=pasta)
    for _ in range(3):
        if git("push", "origin", f"HEAD:{BRANCH}", cwd=pasta, check=False).returncode == 0:
            shutil.rmtree(pasta, ignore_errors=True)
            return 0
        git("pull", "--rebase", "origin", BRANCH, cwd=pasta, check=False)
    return 1


if __name__ == "__main__":
    sys.exit(main())
