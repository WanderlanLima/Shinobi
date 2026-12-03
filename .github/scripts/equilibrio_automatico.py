#!/usr/bin/env python3
"""Equilíbrio automático (workflow "Equilíbrio automático").

  novos    lista os ninjas publicados (produção e dev) que ainda não têm linha na tabela,
           com elemento e função do catálogo, em build/ajuste/novos.json
  aplicar  grava na tabela as linhas novas e os ajustes de vida/dano feitos pelo simulador
           (build/ajuste/linhas.json) e o relatório para o Studio (balance/relatorio.json)
"""
from __future__ import annotations

import datetime as dt
import json
import os
import subprocess
import sys
import unicodedata
from pathlib import Path

TABELA = Path("balance/equilibrio.json")
RELATORIO = Path("balance/relatorio.json")
PASTA = Path("build/ajuste")
REPO = os.environ.get("GITHUB_REPOSITORY", "WanderlanLima/Shinobi")
TAGS = ("ninjas", "ninjas-dev")


def sem_acento(s: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")


def elemento(raw: str | None) -> str | None:
    """Mesma leitura do jogo (CombatParser.normalizeNature), no formato da tabela."""
    s = sem_acento(raw or "").lower()
    if "wind" in s or "vento" in s:
        return "vento"
    if any(k in s for k in ("thunder", "relampago", "trovao", "raio", "lightning")):
        return "relampago"
    if "water" in s or "agua" in s:
        return "agua"
    if any(k in s for k in ("fire", "fogo", "chama")):
        return "fogo"
    if "earth" in s or "terra" in s:
        return "terra"
    return None


def manifesto(tag: str) -> list[dict]:
    def api(*args: str) -> str:
        r = subprocess.run(["gh", "api", *args], capture_output=True, text=True)
        return r.stdout if r.returncode == 0 else ""

    url = api(f"repos/{REPO}/releases/tags/{tag}", "-q", '.assets[] | select(.name=="manifest.json") | .url').strip()
    if not url:
        return []
    texto = api("-H", "Accept: application/octet-stream", url)
    try:
        return json.loads(texto).get("ninjas", [])
    except json.JSONDecodeError:
        return []


def novos() -> None:
    tabela = json.loads(TABELA.read_text(encoding="utf-8"))
    tem = set(tabela.get("ninjas", {}))
    lista: dict[str, dict] = {}
    for tag in TAGS:
        for n in manifesto(tag):
            nid = n.get("id")
            if not nid or nid in tem or nid in lista:
                continue
            lista[nid] = {
                "id": nid,
                "nome": n.get("name") or nid,
                "elemento": elemento(n.get("nature")),
                "funcao": n.get("role"),
            }
    PASTA.mkdir(parents=True, exist_ok=True)
    (PASTA / "novos.json").write_text(json.dumps(list(lista.values()), ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Ninjas publicados sem linha na tabela: {len(lista)}")
    for n in lista.values():
        print(f"  - {n['nome']} ({n['id']}): elemento {n['elemento'] or '?'}, função {n['funcao'] or 'dano'}")


def aplicar() -> None:
    tabela = json.loads(TABELA.read_text(encoding="utf-8"))
    linhas = json.loads((PASTA / "linhas.json").read_text(encoding="utf-8"))
    rel = json.loads((PASTA / "relatorio.json").read_text(encoding="utf-8"))
    ninjas = tabela.setdefault("ninjas", {})
    mudancas = []
    for nid, linha in linhas.items():
        if nid in ninjas:
            antes = ninjas[nid]
            if antes.get("vida") != linha.get("vida") or antes.get("dano") != linha.get("dano"):
                mudancas.append({
                    "id": nid, "nome": antes.get("nome") or nid, "tipo": "ajuste",
                    "vida": [antes.get("vida"), linha.get("vida")], "dano": [antes.get("dano"), linha.get("dano")],
                })
                antes["vida"] = linha.get("vida")
                antes["dano"] = linha.get("dano")
        else:
            ninjas[nid] = linha
            mudancas.append({"id": nid, "nome": linha.get("nome") or nid, "tipo": "novo"})
    TABELA.write_text(json.dumps(tabela, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    rel["geradoEm"] = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    rel["mudancas"] = mudancas
    RELATORIO.write_text(json.dumps(rel, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    resumo = os.environ.get("GITHUB_STEP_SUMMARY")
    linhas_md = ["## Equilíbrio automático", ""]
    if mudancas:
        for m in mudancas:
            if m["tipo"] == "novo":
                linhas_md.append(f"- **{m['nome']}**: entrou na tabela pelos padrões")
            else:
                linhas_md.append(f"- **{m['nome']}**: vida {m['vida'][0]} → {m['vida'][1]}, dano {m['dano'][0]} → {m['dano'][1]}")
    else:
        linhas_md.append("Nada mudou na tabela.")
    linhas_md += ["", "| Ninja | Vitórias | Vida | Dano | Automático |", "|---|---|---|---|---|"]
    for n in rel["ninjas"]:
        marca = {"forte": " ⬆", "fraco": " ⬇"}.get(n["situacao"], "")
        linhas_md.append(f"| {n['nome']} | {n['vitorias']}%{marca} | {n['vida']} | {n['dano']} | {'sim' if n['ajusteAutomatico'] else 'não'} |")
    texto = "\n".join(linhas_md) + "\n"
    print(texto)
    if resumo:
        with open(resumo, "a", encoding="utf-8") as f:
            f.write(texto)


if __name__ == "__main__":
    {"novos": novos, "aplicar": aplicar}[sys.argv[1]]()
