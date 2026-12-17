# Omn9 - painel de atalhos (Etapa 1)
# Servidor Python somente com biblioteca padrao. Sem dependencias.
# Roda no PC Windows; o tablet/celular acessa pelo Wi-Fi e comanda o PC.
import http.server, json, socket, subprocess, os, re, secrets, sys, hashlib, time, base64, threading, queue
import copy, ctypes, shlex, shutil, unicodedata, urllib.request, urllib.error
from pathlib import Path
from urllib.parse import urlparse, parse_qs, unquote

# No .exe (PyInstaller), __file__ aponta para a pasta temporaria de
# extracao; os dados do usuario (atalhos.json, token, aparelhos, icones
# enviados) ficam ao lado do Omn9.exe, e os recursos empacotados
# (logo, icones padrao) sao lidos de sys._MEIPASS.
CONGELADO = bool(getattr(sys, "frozen", False))
BASE = (Path(sys.executable).resolve().parent if CONGELADO
        else Path(__file__).resolve().parent)
RECURSOS = Path(getattr(sys, "_MEIPASS", BASE))
CONFIG = BASE / "atalhos.json"
ICONS_DIR = BASE / "icons"
TOKEN_FILE = BASE / ".omn9-token"
APARELHOS_FILE = BASE / ".omn9-aparelhos.json"
HISTORICO_FILE = BASE / ".omn9-historico.json"
BOAS_VINDAS_FILE = BASE / ".omn9-boas-vindas"
PREFERENCIAS_FILE = BASE / ".omn9-preferencias.json"
# Versao do produto. A atualizacao automatica consulta as Releases
# publicas do GitHub; havendo versao nova, avisa (bandeja + painel) e,
# com o clique do dono, aplica POR CIMA do executavel atual -- como
# nos outros programas: atalhos, aparelhos pareados e preferencias
# ficam intactos, nada e desinstalado nem reconfigurado.
VERSAO = "1.5.0"
URL_VERSAO = os.environ.get("OMN9_URL_VERSAO", "").strip()
URL_RELEASES_API = os.environ.get(
    "OMN9_URL_RELEASES",
    "https://api.github.com/repos/EduAlv12/omn9/releases/latest").strip()
URL_RELEASES_PAGINA = "https://github.com/EduAlv12/omn9/releases"
PORT = int(os.environ.get("OMN9_PORT", "8199"))
IS_WINDOWS = os.name == "nt"

TIPOS = {"programa", "site", "tecla", "volume_mais", "volume_menos", "mudo",
         "captura", "bloquear", "pasta", "comando", "funcao"}

# ---------- atualizacao automatica (por cima, preservando tudo) ----------
_atualizacao_lock = threading.Lock()
_atualizacao = {"disponivel": False, "versao": None, "urlExe": None,
                "urlPagina": URL_RELEASES_PAGINA, "verificando": False,
                "aplicando": False, "erro": None, "ultimaVerificacao": None,
                "etapa": None, "progresso": None, "mensagem": None}

def _marcar_etapa(etapa, progresso=None, mensagem=None):
    with _atualizacao_lock:
        _atualizacao.update(etapa=etapa, progresso=progresso,
                            mensagem=mensagem)
_notificar_bandeja = None  # callback(titulo, texto) registrado pela bandeja

def _partes_versao(v):
    return [int(n) if n.isdigit() else 0
            for n in str(v or "0").strip().lstrip("vV").split(".")]

def versao_mais_nova(nova, atual):
    a, b = _partes_versao(nova), _partes_versao(atual)
    a += [0] * (3 - len(a)); b += [0] * (3 - len(b))
    return a[:3] > b[:3]

def _interpretar_release(dados):
    """Resposta da API do GitHub -> {versao, urlExe, urlPagina} ou None."""
    if not isinstance(dados, dict):
        return None
    tag = str(dados.get("tag_name") or "").strip().lstrip("vV")
    if not tag or not any(c.isdigit() for c in tag):
        return None
    url_exe = None
    for asset in dados.get("assets") or []:
        if isinstance(asset, dict) and asset.get("name") == "Omn9.exe":
            url_exe = asset.get("browser_download_url")
    return {"versao": tag, "urlExe": url_exe,
            "urlPagina": dados.get("html_url") or URL_RELEASES_PAGINA}

def carregar_preferencias():
    prefs = {"verificarAtualizacoes": True, "versaoSilenciada": None}
    try:
        guardado = json.loads(PREFERENCIAS_FILE.read_text(encoding="utf-8"))
        if isinstance(guardado, dict):
            prefs.update(guardado)
    except Exception:
        pass
    return prefs

def salvar_preferencias(prefs):
    try:
        PREFERENCIAS_FILE.write_text(
            json.dumps(prefs, ensure_ascii=False), encoding="utf-8")
    except Exception:
        pass

def estado_atualizacao():
    with _atualizacao_lock:
        estado = dict(_atualizacao)
    prefs = carregar_preferencias()
    estado["versaoAtual"] = VERSAO
    estado["automatica"] = bool(prefs.get("verificarAtualizacoes", True))
    estado["silenciada"] = bool(
        estado["versao"] and prefs.get("versaoSilenciada") == estado["versao"])
    estado["podeAplicar"] = bool(CONGELADO and IS_WINDOWS)
    return estado

def verificar_atualizacao(manual=False):
    """Consulta a ultima release. Falha de rede e silenciosa (manual avisa)."""
    with _atualizacao_lock:
        if _atualizacao["verificando"]:
            return estado_atualizacao()
        _atualizacao["verificando"] = True
    try:
        pedido = urllib.request.Request(URL_RELEASES_API, headers={
            "User-Agent": f"Omn9/{VERSAO}",
            "Accept": "application/vnd.github+json"})
        with urllib.request.urlopen(pedido, timeout=8) as resposta:
            dados = json.loads(resposta.read().decode("utf-8"))
        release = _interpretar_release(dados)
        if release is None:
            raise ValueError("resposta inesperada")
        nova = versao_mais_nova(release["versao"], VERSAO)
        with _atualizacao_lock:
            _atualizacao.update(
                disponivel=nova, versao=release["versao"],
                urlExe=release["urlExe"], urlPagina=release["urlPagina"],
                erro=None, ultimaVerificacao=int(time.time()))
        estado = estado_atualizacao()
        if _notificar_bandeja:
            if nova and not estado["silenciada"]:
                _notificar_bandeja(
                    f"Omn9 {release['versao']} disponível",
                    "Abra o painel para atualizar por cima, sem perder "
                    "atalhos nem aparelhos pareados.")
            elif manual and not nova:
                _notificar_bandeja("Omn9 atualizado",
                                   f"Você já está na versão {VERSAO}.")
        return estado
    except Exception as erro:
        with _atualizacao_lock:
            _atualizacao["erro"] = str(erro)
            _atualizacao["ultimaVerificacao"] = int(time.time())
        if manual and _notificar_bandeja:
            _notificar_bandeja("Não consegui verificar atualizações",
                               "Confira a internet e tente de novo.")
        return estado_atualizacao()
    finally:
        with _atualizacao_lock:
            _atualizacao["verificando"] = False

def _laco_atualizacoes():
    # Primeira verificacao logo apos abrir; depois, a cada 6 horas.
    time.sleep(15)
    while True:
        if carregar_preferencias().get("verificarAtualizacoes", True):
            verificar_atualizacao()
        time.sleep(6 * 60 * 60)

def _limpar_exe_antigo():
    # Sobra da atualizacao anterior (o processo antigo ja saiu).
    for _ in range(10):
        try:
            (BASE / "Omn9.antigo.exe").unlink(missing_ok=True)
            return
        except OSError:
            time.sleep(2)

def aplicar_atualizacao():
    """Baixa o Omn9.exe novo e aplica POR CIMA do atual.

    So o executavel muda: atalhos.json, aparelhos, historico e
    preferencias ao lado ficam intactos. Se qualquer passo falhar
    antes da troca, o programa atual continua como esta.
    """
    estado = estado_atualizacao()
    if not estado["podeAplicar"]:
        return {"ok": False, "erro": "atualizacao por cima so no "
                "Omn9.exe do Windows; baixe a nova versao pelo site",
                "urlPagina": estado["urlPagina"]}
    if not estado["disponivel"] or not estado["urlExe"]:
        return {"ok": False, "erro": "nenhuma versao nova para aplicar"}
    with _atualizacao_lock:
        if _atualizacao["aplicando"]:
            return {"ok": False, "erro": "atualizacao ja em andamento"}
        _atualizacao["aplicando"] = True
        _atualizacao.update(etapa="baixando", progresso=0, erro=None,
                            mensagem="Baixando a nova versão…")
    def _trabalho():
        atual = Path(sys.executable).resolve()
        novo = BASE / "Omn9.novo.exe"
        antigo = BASE / "Omn9.antigo.exe"
        try:
            pedido = urllib.request.Request(estado["urlExe"], headers={
                "User-Agent": f"Omn9/{VERSAO}"})
            with urllib.request.urlopen(pedido, timeout=60) as resposta, \
                    open(novo, "wb") as destino:
                total = int(resposta.headers.get("Content-Length") or 0)
                baixado = 0
                while True:
                    bloco = resposta.read(1024 * 256)
                    if not bloco:
                        break
                    destino.write(bloco)
                    baixado += len(bloco)
                    if total > 0:
                        _marcar_etapa(
                            "baixando",
                            min(99, round(baixado * 100 / total)),
                            "Baixando a nova versão…")
            if novo.stat().st_size < 1024 * 1024:
                raise ValueError("arquivo baixado pequeno demais")
            with open(novo, "rb") as f:
                if f.read(2) != b"MZ":
                    raise ValueError("arquivo baixado nao e um executavel")
            _marcar_etapa("aplicando", 100,
                          "Aplicando por cima da versão atual…")
            # Troca por cima: o executavel em uso pode ser renomeado no
            # Windows; o novo assume o mesmo nome e caminho de sempre.
            antigo.unlink(missing_ok=True)
            os.replace(atual, antigo)
            try:
                os.replace(novo, atual)
            except Exception:
                os.replace(antigo, atual)  # volta atras, nada se perde
                raise
            _marcar_etapa("reiniciando", 100,
                          "Reiniciando o Omn9 já atualizado…")
            ambiente = dict(os.environ)
            ambiente["OMN9_AGUARDAR_PORTA"] = "1"
            subprocess.Popen([str(atual), "--atualizado"], cwd=str(BASE),
                             close_fds=True, env=ambiente)
            # O novo espera a porta liberar (OMN9_AGUARDAR_PORTA);
            # este processo sai ja, sem segurar a porta 8199 -- era
            # essa corrida que fazia a atualizacao "nao mudar nada":
            # o processo novo morria ao tentar abrir na porta ocupada.
            time.sleep(0.4)
            os._exit(0)
        except Exception as erro:
            with _atualizacao_lock:
                _atualizacao["aplicando"] = False
                _atualizacao["etapa"] = "erro"
                _atualizacao["progresso"] = None
                _atualizacao["erro"] = (
                    "A atualização não foi aplicada: "
                    f"{erro}. O Omn9 continua na versão {VERSAO}, "
                    "sem perder nada. Confira a internet e tente de novo.")
                _atualizacao["mensagem"] = _atualizacao["erro"]
            try:
                novo.unlink(missing_ok=True)
            except OSError:
                pass
            if _notificar_bandeja:
                _notificar_bandeja(
                    "A atualização não foi aplicada",
                    "O Omn9 continua na versão atual, sem perder nada. "
                    "Tente de novo pelo painel.")
    threading.Thread(target=_trabalho, daemon=True).start()
    return {"ok": True, "aplicando": True, "versao": estado["versao"]}


# ---------- funcoes prontas ----------
# Catalogo unico: chave -> como executar no Windows.
# ("char", codigo) tecla de midia/sistema via SendKeys; ("tecla", combo)
# combinacao; ("cmd", comando) shell; ("ps", script) PowerShell oculto.
# A pagina tem o mesmo catalogo com nome/icone/cor por grupo (FUNCOES no JS).
def _brilho(delta):
    return ("ps",
        "$b=@(Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightness)[0];"
        "if($b){$n=[Math]::Min(100,[Math]::Max(0,$b.CurrentBrightness"
        f"{delta:+d}));"
        "$m=@(Get-CimInstance -Namespace root/WMI "
        "-ClassName WmiMonitorBrightnessMethods)[0];"
        "if($m){$m.WmiSetBrightness(1,$n)}}")

FUNCOES_EXEC = {
    # Som e midia
    "volume_mais": ("char", 175), "volume_menos": ("char", 174),
    "mudo": ("char", 173), "play_pause": ("char", 179),
    "faixa_seguinte": ("char", 176), "faixa_anterior": ("char", 177),
    "parar_midia": ("char", 178),
    # Tela
    "brilho_mais": _brilho(10), "brilho_menos": _brilho(-10),
    "captura": ("tecla", "win+shift+s"),
    "ferramenta_captura": ("cmd", 'start "" "ms-screenclip:"'),
    "game_bar": ("tecla", "win+g"), "projetar": ("tecla", "win+p"),
    "lupa": ("cmd", "start magnify"), "teclado_virtual": ("cmd", "start osk"),
    # Janelas e areas de trabalho
    "area_trabalho": ("tecla", "win+d"), "visao_tarefas": ("tecla", "win+tab"),
    "alternar_janela": ("tecla", "alt+tab"), "fechar_janela": ("tecla", "alt+f4"),
    "minimizar_tudo": ("tecla", "win+m"),
    "restaurar_janelas": ("tecla", "win+shift+m"),
    "encaixar_esquerda": ("tecla", "win+left"),
    "encaixar_direita": ("tecla", "win+right"),
    "maximizar": ("tecla", "win+up"), "minimizar": ("tecla", "win+down"),
    "novo_desktop": ("tecla", "win+ctrl+d"),
    "desktop_anterior": ("tecla", "win+ctrl+left"),
    "desktop_seguinte": ("tecla", "win+ctrl+right"),
    # Arquivos e pastas
    "explorador": ("cmd", "start explorer"),
    "downloads": ("cmd", "explorer shell:Downloads"),
    "documentos": ("cmd", "explorer shell:Personal"),
    "imagens": ("cmd", "explorer shell:My Pictures"),
    "videos": ("cmd", "explorer shell:My Video"),
    "musicas": ("cmd", "explorer shell:My Music"),
    "pasta_desktop": ("cmd", "explorer shell:Desktop"),
    "lixeira": ("cmd", "explorer shell:RecycleBinFolder"),
    "este_computador": ("cmd", "explorer shell:MyComputerFolder"),
    "esvaziar_lixeira": ("ps", "Clear-RecycleBin -Force -ErrorAction SilentlyContinue"),
    # Sistema e ferramentas
    "configuracoes": ("cmd", 'start "" "ms-settings:"'),
    "wifi": ("cmd", 'start "" "ms-settings:network-wifi"'),
    "bluetooth": ("cmd", 'start "" "ms-settings:bluetooth"'),
    "som_config": ("cmd", 'start "" "ms-settings:sound"'),
    "tela_config": ("cmd", 'start "" "ms-settings:display"'),
    "atualizacoes": ("cmd", 'start "" "ms-settings:windowsupdate"'),
    "gerenciador_tarefas": ("cmd", "start taskmgr"),
    "painel_controle": ("cmd", "start control"),
    "terminal": ("cmd", "start powershell"),
    "prompt": ("cmd", "start cmd"),
    "calculadora": ("cmd", "start calc"),
    "bloco_notas": ("cmd", "start notepad"),
    "paint": ("cmd", "start mspaint"),
    "relogio": ("cmd", 'start "" "ms-clock:"'),
    "emoji": ("tecla", "win+."),
    "area_transferencia": ("tecla", "win+v"),
    # Energia (a pagina pede confirmacao antes das destrutivas)
    "bloquear": ("cmd", "rundll32.exe user32.dll,LockWorkStation"),
    "suspender": ("cmd", "rundll32.exe powrprof.dll,SetSuspendState 0,1,0"),
    "hibernar": ("cmd", "shutdown /h"),
    "sair": ("cmd", "shutdown /l"),
    "reiniciar": ("cmd", "shutdown /r /t 0"),
    "desligar": ("cmd", "shutdown /s /t 0"),
}

PADRAO = {"atalhos": [
    {"id": "vscode", "nome": "VS Code", "tipo": "programa", "alvo": "code", "icone": "img:vscode.png", "cor": "#35705f"},
    {"id": "omniroute", "nome": "OmniRoute", "tipo": "comando", "alvo": "start cmd /k omniroute", "icone": "routes", "cor": "#d99a45"},
    {"id": "chrome", "nome": "Chrome", "tipo": "programa", "alvo": "start chrome", "icone": "img:chrome.png", "cor": "#d99a45"},
    {"id": "volup", "nome": "Volume +", "tipo": "volume_mais", "alvo": "", "icone": "volup", "cor": "#3f8f7d"},
    {"id": "documentos", "nome": "Documentos", "tipo": "pasta", "alvo": "shell:Personal", "icone": "folder", "cor": "#d99a45"},
    {"id": "bloquear", "nome": "Bloquear PC", "tipo": "bloquear", "alvo": "", "icone": "lock", "cor": "#d96f52"},
    {"id": "voldown", "nome": "Volume -", "tipo": "volume_menos", "alvo": "", "icone": "voldown", "cor": "#3f8f7d"},
    {"id": "mudo", "nome": "Mudo", "tipo": "mudo", "alvo": "", "icone": "mute", "cor": "#d97f57"},
    {"id": "captura", "nome": "Captura", "tipo": "captura", "alvo": "", "icone": "camera", "cor": "#d99a45"},
    {"id": "tarefas", "nome": "Tarefas", "tipo": "programa", "alvo": "taskmgr", "icone": "gauge", "cor": "#d99a45"},
    {"id": "terminal", "nome": "Terminal", "tipo": "programa", "alvo": "start powershell", "icone": "terminal", "cor": "#4da38c"},
]}

# ---------- grade: posicao livre ----------
# Grade logica fixa de 6 colunas (tablet/paisagem). Cada atalho guarda
# "coluna"/"linha" (0-based) e "tamanho" (1x1, 2x1, 1x2, 2x2); buracos
# sao preservados. Em telas estreitas as 6 colunas continuam (celulas
# menores), para a posicao salva nunca quebrar; paisagem e o recomendado.
COLUNAS_GRADE = 6
LINHA_MAX = 60
TAMANHOS = {"1x1": (1, 1), "2x1": (2, 1), "1x2": (1, 2), "2x2": (2, 2)}

def _inteiro(valor):
    try:
        return int(valor)
    except (TypeError, ValueError):
        return None

def normalizar_posicoes(atalhos):
    """Valida tamanho/posicao e resolve sobreposicao sem perder atalho.
    Quem tem posicao valida e livre fica; sem posicao (config antiga),
    fora da grade ou sobreposto ganha a primeira celula livre em ordem
    de leitura. Deterministico: a ordem da lista desempata."""
    ocupadas = set()
    pendentes = []
    for a in atalhos:
        if a.get("tamanho") not in TAMANHOS:
            a["tamanho"] = "1x1"
        w, h = TAMANHOS[a["tamanho"]]
        col, lin = _inteiro(a.get("coluna")), _inteiro(a.get("linha"))
        celulas = ({(col + dx, lin + dy) for dx in range(w) for dy in range(h)}
                   if col is not None and lin is not None else set())
        if (celulas and 0 <= col <= COLUNAS_GRADE - w and 0 <= lin <= LINHA_MAX
                and not celulas & ocupadas):
            a["coluna"], a["linha"] = col, lin
            ocupadas |= celulas
        else:
            pendentes.append(a)
    for a in pendentes:
        w, h = TAMANHOS[a["tamanho"]]
        lin = 0
        while True:
            for col in range(COLUNAS_GRADE - w + 1):
                celulas = {(col + dx, lin + dy) for dx in range(w) for dy in range(h)}
                if not celulas & ocupadas:
                    a["coluna"], a["linha"] = col, lin
                    ocupadas |= celulas
                    break
            else:
                lin += 1
                continue
            break
    return atalhos

# ---------- paginas ----------
# Cada atalho pertence a uma pagina (aba). Grade antiga sem "paginas"
# migra para a primeira pagina ("Principal") sem perder posicao/tamanho.
PAGINA_PADRAO = {"id": "principal", "nome": "Principal"}
MAX_PAGINAS = 12

def normalizar_paginas(dados):
    paginas, vistos = [], set()
    for pg in dados.get("paginas") or []:
        if not isinstance(pg, dict):
            continue
        pid = re.sub(r"[^A-Za-z0-9_-]", "", str(pg.get("id", "")))[:40]
        nome = str(pg.get("nome", "")).strip()[:40]
        if not pid or pid in vistos:
            continue
        vistos.add(pid)
        paginas.append({"id": pid, "nome": nome or "Página"})
        if len(paginas) >= MAX_PAGINAS:
            break
    if not paginas:
        paginas = [dict(PAGINA_PADRAO)]
    dados["paginas"] = paginas
    ids = {pg["id"] for pg in paginas}
    for a in dados.get("atalhos", []):
        if isinstance(a, dict) and a.get("pagina") not in ids:
            a["pagina"] = paginas[0]["id"]
    # Posicao livre e por pagina: sobreposicao so conta dentro da aba.
    for pg in paginas:
        normalizar_posicoes([a for a in dados.get("atalhos", [])
                             if isinstance(a, dict)
                             and a.get("pagina") == pg["id"]])
    return dados

# ---------- configuracao ----------
# Cache em memoria (invalidado por mtime/tamanho): tocar num botao nao
# relê nem renormaliza o arquivo a cada vez.
_config_cache = {"chave": None, "dados": None}
_config_lock = threading.Lock()

def carregar_config():
    try:
        st = CONFIG.stat()
        chave = (st.st_mtime_ns, st.st_size)
    except OSError:
        chave = None
    with _config_lock:
        if chave is not None and _config_cache["chave"] == chave:
            return copy.deepcopy(_config_cache["dados"])
    if not CONFIG.exists():
        # Instalacao nova: grade vazia + primeiro uso guiado (boas-vindas
        # com predefinicoes). Quem ja tem atalhos.json nao e afetado.
        dados = normalizar_paginas({"atalhos": [], "primeiroUso": True})
        salvar_config(dados)
        return dados
    try:
        dados = json.loads(CONFIG.read_text(encoding="utf-8"))
        if isinstance(dados, dict) and isinstance(dados.get("atalhos"), list):
            # Migracao: config antiga sem coluna/linha ganha posicoes em
            # ordem de leitura; sobreposicoes sao resolvidas na leitura.
            normalizar_paginas(dados)
            with _config_lock:
                _config_cache.update(chave=chave, dados=copy.deepcopy(dados))
            return dados
    except Exception as e:
        print(f"[Omn9] atalhos.json invalido ({e}); usando padrao sem apagar o arquivo.")
    dados = normalizar_paginas({"atalhos": [], "primeiroUso": True})
    return dados

def salvar_config(dados):
    tmp = CONFIG.with_suffix(".tmp")
    tmp.write_text(json.dumps(dados, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(CONFIG)
    try:
        st = CONFIG.stat()
        chave = (st.st_mtime_ns, st.st_size)
    except OSError:
        chave = None
    with _config_lock:
        _config_cache.update(chave=chave, dados=copy.deepcopy(dados))

# ---------- desfazer persistente + backup inteiro ----------
# Historico em arquivo (sobrevive a fechar o navegador/o Omn9): cada
# salvamento guarda a grade ANTERIOR, ate 20 versoes. Desfazer consome
# a ultima. Configuracoes iguais seguidas nao duplicam.
_historico_lock = threading.Lock()

def _carregar_historico():
    try:
        dados = json.loads(HISTORICO_FILE.read_text(encoding="utf-8"))
        if isinstance(dados, list):
            return [d for d in dados if isinstance(d, dict)][:20]
    except Exception:
        pass
    return []

def _salvar_historico(lista):
    tmp = HISTORICO_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(lista[-20:], ensure_ascii=False),
                   encoding="utf-8")
    tmp.replace(HISTORICO_FILE)

def registrar_historico(anterior):
    if not isinstance(anterior, dict) or "atalhos" not in anterior:
        return
    limpo = {k: copy.deepcopy(anterior.get(k))
             for k in ("atalhos", "paginas", "primeiroUso")}
    with _historico_lock:
        lista = _carregar_historico()
        if lista and lista[-1] == limpo:
            return
        lista.append(limpo)
        _salvar_historico(lista)

def desfazer_historico():
    """Consome a ultima versao guardada e a torna a grade atual."""
    with _historico_lock:
        lista = _carregar_historico()
        if not lista:
            return None
        anterior = lista.pop()
        _salvar_historico(lista)
    erro = validar_config(anterior)
    if erro:
        return None
    salvar_config(anterior)
    return anterior

# Backup inteiro: exportar embute os icones personalizados (base64) no
# JSON; importar restaura os arquivos. So extensoes de imagem, caminho
# sempre dentro de icons/, tamanho limitado -- arquivo de backup
# malicioso nao escreve fora nem enche o disco.
_EXT_ICONES = {".png": "image/png", ".jpg": "image/jpeg",
               ".jpeg": "image/jpeg", ".webp": "image/webp",
               ".svg": "image/svg+xml"}

def _caminho_icone_seguro(relativo):
    rel = Path(str(relativo).replace("\\", "/"))
    if rel.is_absolute() or ".." in rel.parts or not rel.parts:
        return None
    if rel.suffix.lower() not in _EXT_ICONES:
        return None
    destino = (ICONS_DIR / rel).resolve()
    if ICONS_DIR.resolve() not in destino.parents:
        return None
    return destino

def exportar_com_icones():
    dados = carregar_config()
    icones, total = {}, 0
    for a in dados.get("atalhos", []):
        icone = str(a.get("icone", ""))
        if not icone.startswith("img:"):
            continue
        rel = icone[4:]
        if rel in icones:
            continue
        arq = _caminho_icone_seguro(rel)
        if arq is None or not arq.is_file():
            arq = (RECURSOS / "icons" / rel)
            if not arq.is_file():
                continue
        bruto = arq.read_bytes()
        if len(bruto) > 2 * 1024 * 1024 or total + len(bruto) > 20 * 1024 * 1024:
            continue
        total += len(bruto)
        icones[rel] = {"tipo": _EXT_ICONES.get(arq.suffix.lower(),
                                               "application/octet-stream"),
                       "dados": base64.b64encode(bruto).decode("ascii")}
    return {**dados, "versaoOmn9": VERSAO, "icones": icones}

def restaurar_icones(icones):
    """Grava os icones embutidos de um backup. Devolve quantos."""
    if not isinstance(icones, dict):
        return 0
    gravados, total = 0, 0
    for rel, item in list(icones.items())[:200]:
        destino = _caminho_icone_seguro(rel)
        if destino is None or not isinstance(item, dict):
            continue
        try:
            bruto = base64.b64decode(str(item.get("dados", "")),
                                     validate=True)
        except Exception:
            continue
        if not bruto or len(bruto) > 2 * 1024 * 1024:
            continue
        total += len(bruto)
        if total > 20 * 1024 * 1024:
            break
        destino.parent.mkdir(parents=True, exist_ok=True)
        destino.write_bytes(bruto)
        gravados += 1
    return gravados

def validar_config(dados):
    if not isinstance(dados, dict) or not isinstance(dados.get("atalhos"), list):
        return "formato invalido: esperado {\"atalhos\": [...]}"
    if len(dados["atalhos"]) > 400:
        return "atalhos demais (maximo 400)"
    ids = set()
    for a in dados["atalhos"]:
        if not isinstance(a, dict):
            return "atalho invalido"
        for campo in ("id", "nome", "tipo"):
            if not str(a.get(campo, "")).strip():
                return f"atalho sem {campo}"
        if a["tipo"] not in TIPOS:
            return f"tipo desconhecido: {a['tipo']}"
        if a["tipo"] == "funcao" and str(a.get("alvo", "")) not in FUNCOES_EXEC:
            return f"funcao desconhecida: {a.get('alvo')}"
        if a["id"] in ids:
            return f"id duplicado: {a['id']}"
        ids.add(a["id"])
        a.setdefault("alvo", ""); a.setdefault("icone", "grid"); a.setdefault("cor", "#3f8f7d")
        if not re.fullmatch(r"#[0-9a-fA-F]{6}", str(a["cor"])):
            a["cor"] = "#3f8f7d"
    # Paginas + tamanho/posicao por pagina: normaliza (clamp + primeira
    # celula livre se sobreposto ou sem posicao), nunca rejeita a grade
    # inteira por isso. Atalho sem pagina valida cai na primeira.
    normalizar_paginas(dados)
    dados["primeiroUso"] = bool(dados.get("primeiroUso"))
    return None

# ---------- token do editor ----------
def token_editor():
    if TOKEN_FILE.exists():
        t = TOKEN_FILE.read_text(encoding="utf-8").strip()
        if t:
            return t
    t = secrets.token_urlsafe(18)
    TOKEN_FILE.write_text(t, encoding="utf-8")
    return t

TOKEN = token_editor()

def _eh_local(handler):
    return handler.client_address[0] in ("127.0.0.1", "::1")

def _tem_token(handler):
    return secrets.compare_digest(handler.headers.get("X-Omn9-Token", ""), TOKEN)

# ---------- pareamento de aparelhos ----------
# Executar e ler a grade exigem aparelho pareado (antes, qualquer um no
# Wi-Fi comandava o PC). Fluxo: o aparelho pede pareamento -> um codigo
# de 6 digitos aparece NO PC (console, bandeja ou pagina local) -> a
# pessoa digita o codigo no aparelho -> ele recebe uma credencial
# propria, longa e aleatoria, guardada no navegador. No servidor fica
# so o hash (SHA-256) da credencial. O dono ve e revoga aparelhos no
# proprio PC (localhost) ou com o token do editor. Localhost e sempre
# livre, entao ninguem fica trancado fora do proprio PC.
_pareamento_lock = threading.Lock()
_codigo_pendente = {"codigo": None, "expira": 0.0, "nome": ""}
_tentativas = {}  # ip -> [instantes das tentativas recentes]

def _carregar_aparelhos():
    try:
        dados = json.loads(APARELHOS_FILE.read_text(encoding="utf-8"))
        if isinstance(dados, list):
            return [d for d in dados if isinstance(d, dict)]
    except Exception:
        pass
    return []

def _salvar_aparelhos(lista):
    tmp = APARELHOS_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(lista, ensure_ascii=False, indent=2),
                   encoding="utf-8")
    tmp.replace(APARELHOS_FILE)

def _hash_credencial(credencial):
    return hashlib.sha256(credencial.encode("utf-8")).hexdigest()

def novo_codigo_pareamento(nome=""):
    """Gera (ou renova) o codigo de 6 digitos mostrado no PC."""
    codigo = f"{secrets.randbelow(1000000):06d}"
    with _pareamento_lock:
        _codigo_pendente.update(codigo=codigo, expira=time.time() + 300,
                                nome=str(nome)[:60])
    print(f"[Omn9] Codigo de pareamento: {codigo} "
          f"(vale 5 minutos; digite no aparelho)", flush=True)
    return codigo

def codigo_pendente():
    with _pareamento_lock:
        if (_codigo_pendente["codigo"]
                and time.time() < _codigo_pendente["expira"]):
            return dict(_codigo_pendente)
    return None

def confirmar_pareamento(handler, codigo, nome):
    """Confere o codigo e emite a credencial do aparelho.
    Retorna (credencial, erro, status_http)."""
    ip = handler.client_address[0]
    agora = time.time()
    with _pareamento_lock:
        recentes = [t for t in _tentativas.get(ip, []) if agora - t < 600]
        if len(recentes) >= 8:
            _tentativas[ip] = recentes
            return None, "tentativas demais; espere alguns minutos", 429
        recentes.append(agora)
        _tentativas[ip] = recentes
        pendente = dict(_codigo_pendente)
    if not pendente["codigo"] or agora >= pendente["expira"]:
        return None, "codigo expirado; peca um novo no aparelho", 410
    if not secrets.compare_digest(str(codigo).strip(), pendente["codigo"]):
        return None, "codigo incorreto; confira o numero no PC", 401
    credencial = secrets.token_urlsafe(32)
    aparelho = {"id": secrets.token_hex(6),
                "nome": (str(nome).strip()[:60] or pendente["nome"]
                         or "Aparelho"),
                "hash": _hash_credencial(credencial),
                "criado": int(agora), "ultimo": int(agora),
                "permissao": "editar", "bloquearDestrutivas": False,
                "familia": False}
    with _pareamento_lock:
        _codigo_pendente.update(codigo=None, expira=0.0, nome="")
        lista = _carregar_aparelhos()
        lista.append(aparelho)
        _salvar_aparelhos(lista)
    print(f"[Omn9] Aparelho pareado: {aparelho['nome']}", flush=True)
    return credencial, None, 200

# ---------- solicitacao de conexao (aprovar no PC) ----------
# Fluxo principal desde a 1.2, estilo Bluetooth/AirPlay: o aparelho
# encontra o PC na rede, toca nele e pede conexao; o dono aprova na
# janela do PC (ou no painel web) conferindo um codigo de 4 digitos
# igual nos dois lados. QR/codigo de 6 digitos seguem como alternativa.
# A credencial so e entregue uma vez, para quem apresenta o nonce que
# criou a solicitacao; aprovar/recusar exige localhost ou token admin.
_solicitacoes = {}  # id -> dict
_solicitacoes_ip = {}  # ip -> [instantes de criacao recentes]

def _limpar_solicitacoes(agora):
    for sid in [k for k, v in _solicitacoes.items()
                if agora >= v["expira"] and v["estado"] != "aprovado"]:
        del _solicitacoes[sid]
    for sid in [k for k, v in _solicitacoes.items()
                if v["estado"] == "aprovado" and agora >= v["expira"] + 120]:
        del _solicitacoes[sid]

def criar_solicitacao(handler, nome, nonce):
    """Aparelho pede conexao. Retorna (dados, erro, status_http)."""
    ip = handler.client_address[0]
    agora = time.time()
    nome = str(nome).strip()[:60] or "Aparelho"
    nonce = str(nonce).strip()
    if len(nonce) < 16:
        return None, "pedido invalido; atualize o aplicativo", 400
    with _pareamento_lock:
        _limpar_solicitacoes(agora)
        recentes = [t for t in _solicitacoes_ip.get(ip, [])
                    if agora - t < 600]
        pendentes_ip = sum(1 for v in _solicitacoes.values()
                           if v["ip"] == ip and v["estado"] == "pendente")
        if len(recentes) >= 6 or pendentes_ip >= 3:
            _solicitacoes_ip[ip] = recentes
            return None, ("pedidos demais; espere um pouco e tente "
                          "de novo"), 429
        recentes.append(agora)
        _solicitacoes_ip[ip] = recentes
        sid = secrets.token_hex(8)
        conferencia = f"{secrets.randbelow(10000):04d}"
        _solicitacoes[sid] = {
            "id": sid, "nome": nome, "ip": ip,
            "nonceHash": _hash_credencial(nonce),
            "conferencia": conferencia, "estado": "pendente",
            "criado": agora, "expira": agora + 120, "credencial": None}
    print(f"[Omn9] {nome} quer se conectar (codigo {conferencia})",
          flush=True)
    # Abre/foca a janela nativa para o dono aprovar na hora, sem
    # segurar a resposta HTTP. Fora do Windows, o painel web mostra.
    if IS_WINDOWS:
        threading.Thread(target=mostrar_janela_pareamento,
                         daemon=True).start()
    return {"id": sid, "conferencia": conferencia, "estado": "pendente",
            "expiraEm": 120}, None, 200

def solicitacoes_pendentes():
    agora = time.time()
    with _pareamento_lock:
        _limpar_solicitacoes(agora)
        return [{"id": v["id"], "nome": v["nome"],
                 "conferencia": v["conferencia"],
                 "expiraEmSegundos": max(0, int(v["expira"] - agora))}
                for v in sorted(_solicitacoes.values(),
                                key=lambda x: x["criado"])
                if v["estado"] == "pendente" and agora < v["expira"]]

def _solicitacao_do_dono(sid, nonce):
    v = _solicitacoes.get(str(sid))
    if v is None:
        return None
    if not secrets.compare_digest(v["nonceHash"],
                                  _hash_credencial(str(nonce))):
        return None
    return v

def status_solicitacao(sid, nonce):
    agora = time.time()
    with _pareamento_lock:
        _limpar_solicitacoes(agora)
        v = _solicitacao_do_dono(sid, nonce)
        if v is None:
            return {"estado": "expirado"}
        if v["estado"] == "pendente" and agora >= v["expira"]:
            v["estado"] = "expirado"
        resposta = {"estado": v["estado"],
                    "conferencia": v["conferencia"]}
        if v["estado"] == "aprovado" and v["credencial"]:
            # Entrega unica: depois disto a credencial some do servidor.
            resposta["credencial"] = v["credencial"]
            v["credencial"] = None
            v["estado"] = "concluido"
        return resposta

def aprovar_solicitacao(sid):
    agora = time.time()
    with _pareamento_lock:
        _limpar_solicitacoes(agora)
        v = _solicitacoes.get(str(sid))
        if v is None or v["estado"] != "pendente" or agora >= v["expira"]:
            return None, "pedido nao encontrado ou expirado", 410
        credencial = secrets.token_urlsafe(32)
        aparelho = {"id": secrets.token_hex(6), "nome": v["nome"],
                    "hash": _hash_credencial(credencial),
                    "criado": int(agora), "ultimo": int(agora),
                    "permissao": "editar", "bloquearDestrutivas": False,
                    "familia": False}
        lista = _carregar_aparelhos()
        lista.append(aparelho)
        _salvar_aparelhos(lista)
        v["estado"] = "aprovado"
        v["credencial"] = credencial
        nome = v["nome"]
    print(f"[Omn9] Aparelho aprovado e pareado: {nome}", flush=True)
    return {"ok": True, "nome": nome}, None, 200

def recusar_solicitacao(sid):
    with _pareamento_lock:
        v = _solicitacoes.get(str(sid))
        if v is None or v["estado"] != "pendente":
            return None, "pedido nao encontrado", 404
        v["estado"] = "recusado"
        nome = v["nome"]
    print(f"[Omn9] Conexao recusada: {nome}", flush=True)
    return {"ok": True, "nome": nome}, None, 200

def cancelar_solicitacao(sid, nonce):
    with _pareamento_lock:
        v = _solicitacao_do_dono(sid, nonce)
        if v is not None and v["estado"] == "pendente":
            v["estado"] = "cancelado"
    return {"ok": True}


def aparelho_do_pedido(handler):
    credencial = handler.headers.get("X-Omn9-Aparelho", "")
    if not credencial:
        return None
    h = _hash_credencial(credencial)
    for a in _carregar_aparelhos():
        if secrets.compare_digest(str(a.get("hash", "")), h):
            return a
    return None

def pode_usar(handler):
    """Ler a grade e executar: localhost, token do editor ou aparelho
    pareado. Ninguem mais comanda o PC so por estar no Wi-Fi."""
    return (_eh_local(handler) or _tem_token(handler)
            or aparelho_do_pedido(handler) is not None)

def permissoes_aparelho(aparelho):
    """Permissoes de um aparelho pareado. Aparelho antigo (sem os campos)
    mantem o comportamento anterior: executar + editar, sem bloqueio.
    Modo familia = perfil restrito rapido: so executar e sem acoes
    destrutivas, mesmo que os outros campos digam o contrario."""
    if not aparelho:
        return {"permissao": "editar", "bloquearDestrutivas": False,
                "familia": False}
    familia = bool(aparelho.get("familia"))
    permissao = aparelho.get("permissao")
    if permissao not in ("executar", "editar"):
        permissao = "editar"
    bloquear = bool(aparelho.get("bloquearDestrutivas"))
    if familia:
        permissao, bloquear = "executar", True
    return {"permissao": permissao, "bloquearDestrutivas": bloquear,
            "familia": familia}

def pode_editar(handler):
    """Editar: localhost, token do editor ou aparelho pareado com
    permissao de editar. Aparelho 'so executar'/familia nao edita --
    o servidor impoe, nao e so esconder o botao."""
    if _eh_local(handler) or _tem_token(handler):
        return True
    aparelho = aparelho_do_pedido(handler)
    return (aparelho is not None
            and permissoes_aparelho(aparelho)["permissao"] == "editar")

# Acoes que desligam/saem/apagam: bloqueaveis por aparelho.
FUNCOES_DESTRUTIVAS = {"desligar", "reiniciar", "sair", "esvaziar_lixeira",
                       "suspender", "hibernar"}

def acao_destrutiva(atalho):
    return (atalho.get("tipo") == "funcao"
            and str(atalho.get("alvo", "")) in FUNCOES_DESTRUTIVAS)

def pode_executar(handler, atalho):
    """(pode, erro). Localhost/token podem tudo; aparelho com bloqueio
    de destrutivas (ou modo familia) recebe 403 nessas acoes."""
    if _eh_local(handler) or _tem_token(handler):
        return True, None
    aparelho = aparelho_do_pedido(handler)
    if aparelho is None:
        return False, "aparelho nao pareado"
    if (permissoes_aparelho(aparelho)["bloquearDestrutivas"]
            and acao_destrutiva(atalho)):
        return False, ("este aparelho esta em modo restrito e nao pode "
                       "executar acoes destrutivas (desligar, reiniciar, "
                       "sair, esvaziar a lixeira)")
    return True, None

def pode_administrar(handler):
    """Ver/revogar aparelhos: so no proprio PC ou com o token."""
    return _eh_local(handler) or _tem_token(handler)

def pode_atualizar(handler):
    """Atualizar o programa: PC local, token, ou aparelho pareado do
    dono (permissao editar, fora do modo familia). Antes, clicar em
    Atualizar pelo celular caia em 401 e parecia que nada acontecia."""
    if pode_administrar(handler):
        return True
    aparelho = aparelho_do_pedido(handler)
    if aparelho is None:
        return False
    permissoes = permissoes_aparelho(aparelho)
    return (permissoes["permissao"] == "editar"
            and not permissoes["familia"])

# ---------- execucao de acoes (Windows) ----------
# Tempo de resposta: o gargalo era abrir um PowerShell novo (com COM
# WScript.Shell) a cada toque de tecla/midia/volume -- volume abria tres!
# Agora teclas vao direto ao user32 via ctypes (SendInput), sem processo
# nenhum; programas/sites/pastas abrem sem o cmd.exe intermediario quando
# o comando e simples; e a pagina recebe a resposta antes de executar
# (validacao sincrona, execucao em thread -- ver Handler).
SEM_JANELA = 0x08000000 if IS_WINDOWS else 0  # CREATE_NO_WINDOW

def ps(script):
    """PowerShell oculto, so para o que nao tem caminho direto (brilho
    WMI, esvaziar lixeira, fallback de tecla exotica)."""
    subprocess.Popen(["powershell", "-NoProfile", "-Command", script],
                     creationflags=SEM_JANELA)

# --- teclas direto no user32 (SendInput), sem PowerShell ---
_user32 = None
def _carregar_user32():
    global _user32
    if _user32 is None and IS_WINDOWS:
        _user32 = ctypes.windll.user32
        # Sem argtypes, ctypes trata ponteiro/handle como int de 32 bits
        # e estoura em 64 bits ("int too long to convert").
        _user32.SendInput.argtypes = [ctypes.c_uint, ctypes.c_void_p,
                                      ctypes.c_int]
        _user32.SendInput.restype = ctypes.c_uint
    return _user32

class _KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", ctypes.c_ushort), ("wScan", ctypes.c_ushort),
                ("dwFlags", ctypes.c_ulong), ("time", ctypes.c_ulong),
                ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]

class _INPUT(ctypes.Structure):
    class _U(ctypes.Union):
        _fields_ = [("ki", _KEYBDINPUT), ("enchimento", ctypes.c_byte * 32)]
    _anonymous_ = ("u",)
    _fields_ = [("type", ctypes.c_ulong), ("u", _U)]

_KEYUP = 0x0002
_EXTENDIDA = 0x0001
_VK_ESTENDIDAS = {0x5B, 0x5C, 0x25, 0x26, 0x27, 0x28, 0x2D, 0x2E,
                  0x24, 0x23, 0x21, 0x22, 0xA3, 0xA5}

def _enviar_teclas(vks):
    """Pressiona as teclas (codigos VK) na ordem e solta na inversa,
    numa unica chamada SendInput. Retorna False se nao der."""
    u32 = _carregar_user32()
    if u32 is None or not vks:
        return False
    eventos = []
    for vk in vks:
        flags = _EXTENDIDA if vk in _VK_ESTENDIDAS else 0
        eventos.append((vk, flags))
    for vk in reversed(vks):
        flags = _KEYUP | (_EXTENDIDA if vk in _VK_ESTENDIDAS else 0)
        eventos.append((vk, flags))
    entradas = (_INPUT * len(eventos))()
    for i, (vk, flags) in enumerate(eventos):
        entradas[i].type = 1  # INPUT_KEYBOARD
        entradas[i].ki.wVk = vk
        entradas[i].ki.dwFlags = flags
    enviados = u32.SendInput(len(eventos), entradas, ctypes.sizeof(_INPUT))
    return enviados == len(eventos)

def sendkeys_char(code, vezes=1):
    """Tecla de midia/sistema (o codigo ja e o VK: 173 mudo, 174/175
    volume, 176-179 faixas/play). Direto no user32; fallback PowerShell."""
    for _ in range(vezes):
        if not _enviar_teclas([code]):
            ps(f"(New-Object -ComObject WScript.Shell).SendKeys([char]{code})")

TECLAS = {"ctrl": "^", "control": "^", "alt": "%", "shift": "+", "win": "#",
          "windows": "#", "enter": "{ENTER}", "esc": "{ESC}", "tab": "{TAB}",
          "espaco": " ", "space": " ", "backspace": "{BACKSPACE}", "delete": "{DELETE}",
          "del": "{DELETE}", "home": "{HOME}", "end": "{END}", "pageup": "{PGUP}",
          "pagedown": "{PGDN}", "up": "{UP}", "down": "{DOWN}", "left": "{LEFT}",
          "right": "{RIGHT}"}

def combo_para_sendkeys(combo):
    partes = [p.strip().lower() for p in combo.split("+") if p.strip()]
    mods, final = "", ""
    for p in partes:
        if p in ("ctrl", "control", "alt", "shift", "win", "windows"):
            mods += TECLAS[p]
        elif p in TECLAS:
            final = TECLAS[p]
        elif re.fullmatch(r"f([1-9]|1[0-2])", p):
            final = "{" + p.upper() + "}"
        elif len(p) == 1:
            final = "{" + p + "}" if mods else p
        else:
            final = p
    return mods + final

_VK = {"ctrl": 0x11, "control": 0x11, "alt": 0x12, "shift": 0x10,
       "win": 0x5B, "windows": 0x5B, "enter": 0x0D, "esc": 0x1B,
       "escape": 0x1B, "tab": 0x09, "espaco": 0x20, "space": 0x20,
       "backspace": 0x08, "delete": 0x2E, "del": 0x2E, "home": 0x24,
       "end": 0x23, "pageup": 0x21, "pagedown": 0x22, "up": 0x26,
       "down": 0x28, "left": 0x25, "right": 0x27, "insert": 0x2D,
       ".": 0xBE, ",": 0xBC, ";": 0xBA, "-": 0xBD, "=": 0xBB,
       "/": 0xBF, "\\": 0xDC, "[": 0xDB, "]": 0xDD, "'": 0xDE, "`": 0xC0}
_VK.update({chr(c): c for c in range(ord("A"), ord("Z") + 1)})
_VK.update({str(d): 0x30 + d for d in range(10)})
_VK.update({f"f{n}": 0x6F + n for n in range(1, 13)})

def combo_para_vks(combo):
    """'ctrl+shift+s' -> [VK_CONTROL, VK_SHIFT, VK_S]. None se alguma
    tecla nao tiver VK conhecido (ai cai para o SendKeys antigo)."""
    partes = [p.strip().lower() for p in combo.split("+") if p.strip()]
    if not partes:
        return None
    vks = []
    for p in partes:
        vk = _VK.get(p) or _VK.get(p.upper())
        if vk is None:
            return None
        vks.append(vk)
    return vks

def enviar_combo(combo):
    vks = combo_para_vks(combo)
    if vks and _enviar_teclas(vks):
        return
    ps(f"(New-Object -ComObject WScript.Shell).SendKeys('{combo_para_sendkeys(combo)}')")

# --- abrir programas/sites/pastas sem cmd.exe intermediario ---
def _abrir_direto(alvo):
    """Tenta abrir sem shell. Retorna True se conseguiu; False pede o
    caminho antigo com shell (comandos complexos do usuario)."""
    alvo = alvo.strip()
    if not alvo or re.search(r"[&|<>^%]", alvo):
        return False
    # start "" "ms-settings:" / start "" "https://..." -> ShellExecute
    m = re.fullmatch(r'start\s+""\s+"([^"]+)"', alvo, re.I)
    if m:
        os.startfile(m.group(1)); return True
    # explorer shell:Downloads / explorer "shell:AppsFolder\\App"
    m = re.fullmatch(r'explorer\s+"?(shell:[^"]+)"?', alvo, re.I)
    if m:
        subprocess.Popen(["explorer", m.group(1)], creationflags=SEM_JANELA)
        return True
    # rundll32.exe user32.dll,LockWorkStation e shutdown /s /t 0
    m = re.match(r"^(rundll32\.exe|shutdown(?:\.exe)?)\s+(.+)$", alvo, re.I)
    if m:
        subprocess.Popen([m.group(1)] + m.group(2).split(),
                         creationflags=SEM_JANELA)
        return True
    # start <programa> simples (start chrome, start calc, start powershell)
    m = re.fullmatch(r"start\s+([^\s]+)", alvo, re.I)
    if m:
        alvo = m.group(1)
    # "C:\\caminho com espaco\\app.exe" args / app.exe args / token unico
    try:
        partes = shlex.split(alvo, posix=True)
    except ValueError:
        return False
    if not partes:
        return False
    exe = partes[0]
    caminho = exe if os.path.isabs(exe) else shutil.which(exe)
    if caminho:
        subprocess.Popen([caminho] + partes[1:], creationflags=SEM_JANELA)
        return True
    if len(partes) == 1:
        # ShellExecute resolve App Paths (ex.: "chrome") e protocolos.
        try:
            os.startfile(exe); return True
        except OSError:
            return False
    return False

def _popen(alvo):
    try:
        if _abrir_direto(alvo):
            return
    except OSError:
        pass  # caminho direto falhou: tenta o jeito antigo, com shell
    subprocess.Popen(alvo, shell=True, creationflags=SEM_JANELA)

def validar_acao(atalho):
    """Validacao sincrona (rapida) antes de responder a pagina; a
    execucao em si vai em thread para o toque responder na hora."""
    tipo, alvo = atalho["tipo"], str(atalho.get("alvo", "")).strip()
    if tipo not in TIPOS:
        raise ValueError(f"tipo desconhecido: {tipo}")
    if tipo in ("programa", "comando", "pasta", "tecla") and not alvo:
        raise ValueError("alvo vazio")
    if tipo == "site" and not re.match(r"https?://", alvo):
        raise ValueError("URL deve comecar com http:// ou https://")
    if tipo == "funcao" and alvo not in FUNCOES_EXEC:
        raise ValueError(f"funcao desconhecida: {alvo}")

def executar(atalho):
    tipo, alvo = atalho["tipo"], str(atalho.get("alvo", "")).strip()
    if not IS_WINDOWS:
        raise RuntimeError("acoes so executam no Windows (servidor em modo de teste)")
    validar_acao(atalho)
    if tipo in ("programa", "comando"):
        _popen(alvo)
    elif tipo == "site":
        os.startfile(alvo)
    elif tipo == "pasta":
        if alvo.startswith("shell:"):
            subprocess.Popen(["explorer", alvo], creationflags=SEM_JANELA)
        else:
            os.startfile(alvo)
    elif tipo == "tecla":
        enviar_combo(alvo)
    elif tipo == "volume_mais": sendkeys_char(175, 3)
    elif tipo == "volume_menos": sendkeys_char(174, 3)
    elif tipo == "mudo": sendkeys_char(173)
    elif tipo == "captura": enviar_combo("win+shift+s")
    elif tipo == "bloquear":
        subprocess.Popen(["rundll32.exe", "user32.dll,LockWorkStation"],
                         creationflags=SEM_JANELA)
    elif tipo == "funcao":
        modo, valor = FUNCOES_EXEC[alvo]
        if modo == "char":
            sendkeys_char(valor, 3 if alvo.startswith("volume_") else 1)
        elif modo == "tecla":
            enviar_combo(valor)
        elif modo == "ps":
            ps(valor)
        else:
            _popen(valor)

# ---------- programas instalados (Windows) ----------
# O servidor roda no proprio PC, entao ele enxerga o Menu Iniciar e os apps
# da Store. Nao precisa de .exe para isso; o .exe da Etapa 2 so empacota.
_prog_cache = {"ts": 0, "dados": None}
_prog_lock = threading.Lock()
PROG_TTL = 120  # segundos

_PS_PROGRAMAS = r"""
$ErrorActionPreference = 'SilentlyContinue'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$shell = New-Object -ComObject WScript.Shell
$raizes = @("$env:ProgramData\Microsoft\Windows\Start Menu\Programs",
            "$env:AppData\Microsoft\Windows\Start Menu\Programs")
$itens = @()
foreach ($raiz in $raizes) {
  Get-ChildItem -Path $raiz -Recurse -Filter *.lnk -ErrorAction SilentlyContinue | ForEach-Object {
    try {
      $s = $shell.CreateShortcut($_.FullName)
      $itens += @{ nome = $_.BaseName; alvo = $s.TargetPath; args = $s.Arguments;
                   lnk = $_.FullName; fonte = 'menu' }
    } catch {}
  }
}
try {
  Get-StartApps | ForEach-Object {
    $itens += @{ nome = $_.Name; alvo = ('shell:AppsFolder\' + $_.AppID);
                 args = ''; lnk = ''; fonte = 'store' }
  }
} catch {}
ConvertTo-Json -InputObject @($itens) -Depth 3 -Compress
"""

def _rodar_ps(script, timeout=25):
    """Roda PowerShell sem janela, script via -EncodedCommand (sem briga de aspas)."""
    cod = base64.b64encode(script.encode("utf-16-le")).decode("ascii")
    r = subprocess.run(
        ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass",
         "-EncodedCommand", cod],
        capture_output=True, timeout=timeout,
        creationflags=0x08000000 if IS_WINDOWS else 0)
    return r.stdout.decode("utf-8", "replace").strip()

# Programas que ja vem com o Windows, mesmo fora de C:\Windows (ex.: Edge).
_EXES_WINDOWS = {
    "explorer.exe", "notepad.exe", "calc.exe", "mspaint.exe", "cmd.exe",
    "powershell.exe", "taskmgr.exe", "control.exe", "regedit.exe", "mmc.exe",
    "msinfo32.exe", "dxdiag.exe", "cleanmgr.exe", "dfrgui.exe", "charmap.exe",
    "magnify.exe", "osk.exe", "snippingtool.exe", "wmplayer.exe",
    "iexplore.exe", "msedge.exe", "mstsc.exe", "wordpad.exe", "write.exe",
    "powershell_ise.exe", "wscript.exe", "cscript.exe", "rundll32.exe",
}
_NOMES_WINDOWS = {
    "bloco de notas", "notepad", "calculadora", "calculator", "paint",
    "explorador de arquivos", "file explorer", "prompt de comando",
    "command prompt", "windows powershell", "gerenciador de tarefas",
    "task manager", "painel de controle", "control panel",
    "configurações", "settings", "microsoft edge", "ferramenta de captura",
    "snipping tool", "mapa de caracteres", "character map", "lupa",
    "magnifier", "teclado virtual", "on-screen keyboard",
    "conexão de área de trabalho remota", "remote desktop connection",
    "limpeza de disco", "disk cleanup", "informações do sistema",
    "system information", "windows media player", "wordpad",
    "ferramentas do windows", "windows tools", "acessórios do windows",
    "windows accessories", "sistema do windows", "windows system",
}

def categoria_programa(nome, alvo, fonte):
    """'windows' (ja vem com o Windows), 'store' (Microsoft Store) ou
    'instalados' (terceiros). Heuristica pelo caminho do alvo e nomes
    conhecidos do sistema."""
    caminho = str(alvo or "").replace("/", "\\").lower()
    if fonte == "store" or "\\windowsapps\\" in caminho:
        return "store"
    if (re.match(r"^[a-z]:\\windows\\", caminho)
            or caminho.startswith("%windir%") or caminho.startswith("%systemroot%")
            or "\\system32\\" in caminho or "\\syswow64\\" in caminho
            or Path(caminho).name in _EXES_WINDOWS
            or str(nome or "").strip().lower() in _NOMES_WINDOWS):
        return "windows"
    return "instalados"

def _comando_programa(p):
    alvo, args = p["alvo"], (p.get("args") or "").strip()
    if p["fonte"] == "store":
        return f'explorer "{alvo}"'
    cmd = f'"{alvo}"' if " " in alvo else alvo
    return f"{cmd} {args}".strip()

def detectar_programas():
    """Lista programas do Menu Iniciar + apps da Store. Cache curto em memoria."""
    if not IS_WINDOWS:
        return {"programas": [], "aviso": "A detecção de programas só funciona "
                "com o Omn9 rodando no PC Windows. Aqui você pode digitar o comando."}
    agora = time.time()
    with _prog_lock:
        if _prog_cache["dados"] is not None and agora - _prog_cache["ts"] < PROG_TTL:
            return _prog_cache["dados"]
    bruto = []
    try:
        saida = _rodar_ps(_PS_PROGRAMAS, timeout=30)
        dados = json.loads(saida) if saida else []
        bruto = dados if isinstance(dados, list) else [dados]
    except Exception as e:
        print(f"[Omn9] deteccao de programas falhou ({e})")
        return {"programas": [], "aviso": "Não consegui ler os programas do PC agora. "
                "Você pode digitar o comando manualmente."}
    vistos, programas = {}, []
    for p in bruto:
        if not isinstance(p, dict):
            continue
        nome = str(p.get("nome") or "").strip()
        alvo = str(p.get("alvo") or "").strip()
        fonte = p.get("fonte") if p.get("fonte") in ("menu", "store") else "menu"
        if not nome or not alvo:
            continue
        if re.search(r"uninstall|desinstalar|remover programa", nome, re.I):
            continue
        chave = nome.lower()
        # Menu Iniciar (com .exe de verdade) ganha do app da Store de mesmo nome.
        if chave in vistos and not (vistos[chave]["fonte"] == "store" and fonte == "menu"):
            continue
        item = {"id": hashlib.sha1(f"{nome}|{alvo}|{p.get('args','')}".encode()).hexdigest()[:12],
                "nome": nome, "fonte": fonte,
                "categoria": categoria_programa(nome, alvo, fonte),
                "exe": alvo if fonte == "menu" else "",
                "lnk": str(p.get("lnk") or "")}
        item["comando"] = _comando_programa({**p, "alvo": alvo, "fonte": fonte})
        vistos[chave] = item
    programas = sorted(vistos.values(), key=lambda x: x["nome"].lower())[:300]
    resultado = {"programas": programas, "aviso": ""}
    with _prog_lock:
        _prog_cache.update(ts=agora, dados=resultado)
    return resultado

# Icones HD: cache versionado em icons/programas/v2/ para invalidar os
# PNGs borrados (32px) da versao anterior ja cacheados no PC do usuario.
# Atalhos antigos apontando para programas/<id>.png sao servidos da v2.
_PS_ICONE_HD = r"""
$ErrorActionPreference = 'SilentlyContinue'
Add-Type -AssemblyName System.Drawing
Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class Omn9Icone {
  [DllImport("user32.dll", CharSet = CharSet.Auto)]
  public static extern int PrivateExtractIcons(string arquivo, int indice,
    int cx, int cy, IntPtr[] icones, int[] ids, uint total, uint flags);
  [DllImport("user32.dll")]
  public static extern bool DestroyIcon(IntPtr icone);
}
"@
$destino = '__DESTINO__'
foreach ($origem in @(__ORIGENS__)) {
  if (-not $origem -or -not (Test-Path -LiteralPath $origem)) { continue }
  $icone = $null
  # 1) Maior imagem do recurso (jumbo 256x256); o ExtractAssociatedIcon
  #    padrao pega 32px e borra no cartao grande.
  try {
    $handles = New-Object IntPtr[] 1
    $ids = New-Object int[] 1
    $n = [Omn9Icone]::PrivateExtractIcons($origem, 0, 256, 256, $handles, $ids, 1, 0)
    if ($n -gt 0 -and $handles[0] -ne [IntPtr]::Zero) {
      $icone = [System.Drawing.Icon]::FromHandle($handles[0]).Clone()
      [Omn9Icone]::DestroyIcon($handles[0]) | Out-Null
    }
  } catch {}
  # 2) Fallback: icone associado padrao.
  if (-not $icone) {
    try { $icone = [System.Drawing.Icon]::ExtractAssociatedIcon($origem) } catch {}
  }
  if (-not $icone) { continue }
  try {
    $lado = [Math]::Max($icone.Width, $icone.Height)
    $bmp = New-Object System.Drawing.Bitmap($lado, $lado)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.Clear([System.Drawing.Color]::Transparent)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.DrawIcon($icone, 0, 0)
    $g.Dispose()
    $bmp.Save($destino, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose(); $icone.Dispose()
    break
  } catch { try { $icone.Dispose() } catch {} }
}
"""

def icone_programa(pid):
    """Extrai (e cacheia em icons/programas/v2/) o icone real do programa
    na maior resolucao disponivel (ate 256px). Retorna o PNG ou None.
    Chamado sob demanda, um por vez."""
    destino = ICONS_DIR / "programas" / "v2" / f"{pid}.png"
    if destino.exists() and destino.stat().st_size > 0:
        return destino
    if not IS_WINDOWS or not re.fullmatch(r"[0-9a-f]{12}", pid or ""):
        return None
    prog = next((p for p in detectar_programas()["programas"] if p["id"] == pid), None)
    if not prog:
        return None
    origens = [o for o in (prog["exe"], prog["lnk"]) if o]
    if not origens:
        return None
    destino.parent.mkdir(parents=True, exist_ok=True)
    esc = lambda s: str(s).replace("'", "''")
    script = (_PS_ICONE_HD
              .replace("__DESTINO__", esc(destino))
              .replace("__ORIGENS__", ",".join(f"'{esc(o)}'" for o in origens)))
    try:
        _rodar_ps(script, timeout=20)
    except Exception as e:
        print(f"[Omn9] icone de {prog['nome']} falhou ({e})")
        return None
    return destino if destino.exists() and destino.stat().st_size > 0 else None

# ---------- grade ideal por questionario (regras locais) ----------
# Sem chave de API, nada sai do PC: o questionario monta a grade com
# regras locais transparentes (uso principal + respostas + programas
# detectados, so com consentimento) e devolve uma PROPOSTA para previa
# editavel -- quem aplica e a pessoa, depois de conferir.
# PONTO DE EXTENSAO (IA futura): se um dia o dono fornecer uma chave
# (ex.: variavel OMN9_IA_API_KEY), gerar_grade_questionario pode chamar
# a API com as respostas e a lista de programas (com consentimento) e
# devolver a mesma estrutura {"atalhos": [...], "explicacao": [...]};
# a previa editavel e a aplicacao nao mudam. Hoje nenhuma chamada
# externa e feita e nenhuma chave e pedida ou guardada.
def _sem_acento(texto):
    return "".join(c for c in unicodedata.normalize("NFKD", str(texto))
                   if not unicodedata.combining(c)).lower()

# uso -> (funcoes, sites, palavras-chave de programas, pagina sugerida)
_USOS_QUESTIONARIO = {
    "programar": (["terminal", "captura", "gerenciador_tarefas",
                   "alternar_janela", "documentos", "novo_desktop"],
                  [("GitHub", "https://github.com", "code", "#a98a63")],
                  ["visual studio code", "vs code", "code", "cursor",
                   "pycharm", "intellij", "android studio", "git"],
                  "Programação"),
    "estudos": (["documentos", "downloads", "calculadora", "bloco_notas",
                 "captura", "relogio"],
                [("Google Drive", "https://drive.google.com", "folder", "#d99a45"),
                 ("Google Docs", "https://docs.google.com", "note", "#3f8f7d"),
                 ("YouTube", "https://www.youtube.com", "play", "#d96f52")],
                ["word", "excel", "powerpoint", "notion", "obsidian",
                 "anki", "zoom", "teams"],
                "Estudos"),
    "trabalho": (["documentos", "downloads", "explorador", "configuracoes",
                  "captura", "area_trabalho"],
                 [("Gmail", "https://mail.google.com", "note", "#d96f52")],
                 ["word", "excel", "powerpoint", "outlook", "teams",
                  "slack", "notion"],
                 "Trabalho"),
    "jogos": (["game_bar", "volume_menos", "mudo", "volume_mais",
               "play_pause", "captura", "gerenciador_tarefas", "projetar"],
              [],
              ["steam", "discord", "epic", "riot", "minecraft",
               "roblox", "battle.net"],
              "Jogos"),
    "midia": (["volume_menos", "mudo", "volume_mais", "play_pause",
               "faixa_anterior", "faixa_seguinte", "projetar", "brilho_mais"],
              [("YouTube", "https://www.youtube.com", "play", "#d96f52"),
               ("Netflix", "https://www.netflix.com", "video", "#d96f52")],
              ["spotify", "vlc", "netflix", "prime video"],
              "Mídia"),
    "casa": (["volume_menos", "mudo", "volume_mais", "play_pause",
              "explorador", "documentos", "configuracoes", "bloquear"],
             [("YouTube", "https://www.youtube.com", "play", "#d96f52")],
             ["spotify", "chrome", "edge", "whatsapp"],
             "Casa"),
}
# nomes/icone/cor das funcoes no servidor (espelho resumido do JS)
_FUNCAO_ROTULO = {
    "volume_mais": ("Volume +", "volup", "#3f8f7d"),
    "volume_menos": ("Volume -", "voldown", "#3f8f7d"),
    "mudo": ("Mudo", "mute", "#d97f57"),
    "play_pause": ("Play/Pausar", "play", "#4da38c"),
    "faixa_seguinte": ("Próxima faixa", "next", "#4da38c"),
    "faixa_anterior": ("Faixa anterior", "prev", "#4da38c"),
    "captura": ("Captura", "camera", "#d99a45"),
    "bloquear": ("Bloquear PC", "lock", "#d96f52"),
    "explorador": ("Explorador", "folder", "#d99a45"),
    "downloads": ("Downloads", "download", "#3f8f7d"),
    "documentos": ("Documentos", "folder", "#d99a45"),
    "configuracoes": ("Configurações", "gear", "#8a7762"),
    "gerenciador_tarefas": ("Tarefas", "gauge", "#d99a45"),
    "terminal": ("Terminal", "terminal", "#4da38c"),
    "area_trabalho": ("Área de trabalho", "desktop", "#3f8f7d"),
    "alternar_janela": ("Alternar janela", "window", "#3f8f7d"),
    "novo_desktop": ("Nova área de trabalho", "desktop", "#d99a45"),
    "calculadora": ("Calculadora", "calc", "#d99a45"),
    "bloco_notas": ("Bloco de Notas", "note", "#a98a63"),
    "relogio": ("Relógio", "clock", "#3f8f7d"),
    "game_bar": ("Barra de Jogos", "game", "#4da38c"),
    "projetar": ("Projetar", "monitor", "#3f8f7d"),
    "brilho_mais": ("Brilho +", "sun", "#d99a45"),
    "desligar": ("Desligar", "power", "#d96f52"),
    "reiniciar": ("Reiniciar", "refresh", "#d99a45"),
}

def gerar_grade_questionario(respostas, programas=None):
    """Regras locais transparentes. respostas: uso, energia (bool),
    quantidade ('poucos'|'muitos'), consentimentoProgramas (bool).
    programas: lista detectada (so usada com consentimento).
    Devolve proposta valida: posicoes sem sobreposicao numa pagina nova."""
    respostas = respostas if isinstance(respostas, dict) else {}
    uso = str(respostas.get("uso", "casa"))
    if uso not in _USOS_QUESTIONARIO:
        uso = "casa"
    funcoes, sites, chaves, nome_pagina = _USOS_QUESTIONARIO[uso]
    explicacao = [f"Uso principal: {uso} — base de funções e sites desse perfil."]
    itens = []  # (nome, tipo, alvo, icone, cor, tamanho, motivo)
    vistos = set()
    def entra(nome, tipo, alvo, icone, cor, tamanho, motivo):
        chave = (tipo, str(alvo).lower())
        if chave in vistos:
            return
        vistos.add(chave)
        itens.append((nome, tipo, alvo, icone, cor, tamanho, motivo))
    # Programas reais primeiro (grandes, no topo), so com consentimento.
    if respostas.get("consentimentoProgramas") and programas:
        achados = 0
        for prog in programas:
            nome_norm = _sem_acento(prog.get("nome", ""))
            if any(c in nome_norm for c in chaves):
                entra(prog["nome"], "programa", prog.get("comando", ""),
                      f"img:programas/v2/{prog['id']}.png", "#3f8f7d",
                      "2x1" if achados == 0 else "1x1",
                      "programa detectado neste PC")
                achados += 1
                if achados >= 4:
                    break
        explicacao.append(
            f"{achados} programa(s) detectado(s) combinando com o perfil "
            "entraram com ícone real." if achados else
            "Nenhum programa detectado combinou com o perfil; entraram "
            "funções e sites.")
    else:
        explicacao.append("Sem consentimento para usar a lista de "
                          "programas: só funções prontas e sites.")
    for nome, url, icone, cor in sites:
        entra(nome, "site", url, icone, cor, "2x1", "site do perfil")
    limite = 18 if respostas.get("quantidade") == "muitos" else 12
    for chave in funcoes:
        nome, icone, cor = _FUNCAO_ROTULO.get(chave, (chave, "grid", "#3f8f7d"))
        entra(nome, "funcao", chave, icone, cor, "1x1", "função do perfil")
    if respostas.get("energia"):
        for chave in ("desligar", "reiniciar"):
            nome, icone, cor = _FUNCAO_ROTULO[chave]
            entra(nome, "funcao", chave, icone, cor, "1x1",
                  "você pediu controles de energia (pedem confirmação)")
        explicacao.append("Controles de energia incluídos a seu pedido; "
                          "eles pedem confirmação antes de executar.")
    itens = itens[:limite]
    pagina_id = "ideal-" + secrets.token_hex(3)
    atalhos = [{"id": "q" + secrets.token_hex(4), "nome": nome,
                "tipo": tipo, "alvo": alvo, "icone": icone, "cor": cor,
                "tamanho": tamanho, "pagina": pagina_id, "motivo": motivo}
               for nome, tipo, alvo, icone, cor, tamanho, motivo in itens]
    normalizar_posicoes(atalhos)  # primeira celula livre, sem sobrepor
    return {"pagina": {"id": pagina_id, "nome": nome_pagina},
            "atalhos": atalhos, "explicacao": explicacao}

# ---------- descoberta do PC na rede local ----------
# O navegador nao descobre sozinho (sem mDNS no stdlib de forma
# confiavel entre sistemas), mas o app Android e ferramentas da rede
# sim: o Omn9 responde a um broadcast UDP "OMN9-DESCOBRIR" com nome
# amigavel, IP e porta. IP mudou, o aparelho acha o PC de novo sem
# digitar numero. O nome amigavel tambem aparece no painel.
PORTA_DESCOBERTA = int(os.environ.get("OMN9_PORTA_DESCOBERTA", "8198"))

def nome_pc():
    return (os.environ.get("OMN9_NOME_PC", "").strip()
            or socket.gethostname() or "PC")

def _responder_descoberta():
    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("", PORTA_DESCOBERTA))
    except OSError as e:
        print(f"[Omn9] descoberta UDP indisponivel ({e})")
        return
    while True:
        try:
            dados, origem = sock.recvfrom(512)
            if b"OMN9-DESCOBRIR" not in dados:
                continue
            resposta = json.dumps({
                "app": "Omn9", "nome": nome_pc(), "porta": PORT,
                "endereco": f"http://{ip_local()}:{PORT}",
            }).encode("utf-8")
            sock.sendto(resposta, origem)
        except OSError:
            continue


# ---------- QR code (Python puro, sem dependencia) ----------
# Codificador QR minimo: modo byte, correcao M, versoes 1-6 (sobra
# para a URL de pareamento). Gera SVG para a tela de boas-vindas e de
# Aparelhos: o celular escaneia e ja abre pareando. Nada e baixado.
_QR_EXP = [0] * 512
_QR_LOG = [0] * 256
_x = 1
for _i in range(255):
    _QR_EXP[_i] = _x; _QR_LOG[_x] = _i
    _x <<= 1
    if _x & 0x100: _x ^= 0x11D
for _i in range(255, 512): _QR_EXP[_i] = _QR_EXP[_i - 255]

def _qr_mul(a, b):
    return 0 if a == 0 or b == 0 else _QR_EXP[_QR_LOG[a] + _QR_LOG[b]]

def _qr_ecc(dados, n_ecc):
    # Polinomio gerador de Reed-Solomon e resto da divisao.
    gerador = [1]
    for i in range(n_ecc):
        novo = [0] * (len(gerador) + 1)
        for j, coef in enumerate(gerador):
            novo[j] ^= coef
            novo[j + 1] ^= _qr_mul(coef, _QR_EXP[i])
        gerador = novo
    resto = [0] * n_ecc
    for byte in dados:
        fator = byte ^ resto.pop(0)
        resto.append(0)
        if fator:
            for i in range(n_ecc):
                resto[i] ^= _qr_mul(gerador[i + 1], fator)
    return resto

# versao -> (codewords de dados, ecc por bloco, blocos, centros alinhamento)
_QR_VERSOES = {1: (16, 10, 1, []), 2: (28, 16, 1, [6, 18]),
               3: (44, 26, 1, [6, 22]), 4: (64, 18, 2, [6, 26]),
               5: (86, 24, 2, [6, 30]), 6: (108, 16, 4, [6, 34])}

def _qr_bits(texto):
    bruto = texto.encode("utf-8")
    versao = next((v for v, (dc, _, _, _) in _QR_VERSOES.items()
                   if len(bruto) <= dc - 2), None)
    if versao is None:
        raise ValueError("texto longo demais para o QR de pareamento")
    dc_total, n_ecc, n_blocos, _ = _QR_VERSOES[versao]
    bits = []
    def por(valor, n):
        bits.extend((valor >> (n - 1 - i)) & 1 for i in range(n))
    por(0b0100, 4); por(len(bruto), 8)
    for b in bruto: por(b, 8)
    por(0, min(4, dc_total * 8 - len(bits)))
    while len(bits) % 8: bits.append(0)
    dados = [int("".join(map(str, bits[i:i + 8])), 2)
             for i in range(0, len(bits), 8)]
    for i in range(dc_total - len(dados)):
        dados.append(0xEC if i % 2 == 0 else 0x11)
    por_bloco = dc_total // n_blocos
    blocos = [dados[i * por_bloco:(i + 1) * por_bloco]
              for i in range(n_blocos)]
    eccs = [_qr_ecc(b, n_ecc) for b in blocos]
    finais = []
    for i in range(por_bloco):
        for b in blocos: finais.append(b[i])
    for i in range(n_ecc):
        for e in eccs: finais.append(e[i])
    saida = []
    for b in finais: saida.extend((b >> (7 - i)) & 1 for i in range(8))
    saida.extend([0] * (0 if versao == 1 else 7))  # bits de resto
    return versao, saida

def _qr_matriz(texto, mascara):
    versao, bits = _qr_bits(texto)
    tam = 17 + 4 * versao
    m = [[None] * tam for _ in range(tam)]
    def por(x, y, v):
        if 0 <= x < tam and 0 <= y < tam: m[y][x] = v
    def localizador(cx, cy):
        for dy in range(-4, 5):
            for dx in range(-4, 5):
                dist = max(abs(dx), abs(dy))
                por(cx + dx, cy + dy, 1 if dist != 2 and dist != 4 else 0)
    localizador(3, 3); localizador(tam - 4, 3); localizador(3, tam - 4)
    for i in range(tam):
        if m[6][i] is None: m[6][i] = 1 if i % 2 == 0 else 0
        if m[i][6] is None: m[i][6] = 1 if i % 2 == 0 else 0
    centros = _QR_VERSOES[versao][3]
    for cy in centros:
        for cx in centros:
            if m[cy][cx] is not None: continue
            for dy in range(-2, 3):
                for dx in range(-2, 3):
                    m[cy + dy][cx + dx] = \
                        1 if max(abs(dx), abs(dy)) != 1 else 0
    # Reserva da informacao de formato + modulo escuro.
    for i in range(9):
        if m[8][i] is None: m[8][i] = 0
        if m[i][8] is None: m[i][8] = 0
    for i in range(8):
        if m[8][tam - 1 - i] is None: m[8][tam - 1 - i] = 0
        if m[tam - 1 - i][8] is None: m[tam - 1 - i][8] = 0
    m[tam - 8][8] = 1
    def mascara_bit(x, y):
        return ((x + y) % 2 == 0 if mascara == 0 else
                y % 2 == 0 if mascara == 1 else
                x % 3 == 0 if mascara == 2 else
                (x + y) % 3 == 0 if mascara == 3 else
                (y // 2 + x // 3) % 2 == 0 if mascara == 4 else
                (x * y) % 2 + (x * y) % 3 == 0 if mascara == 5 else
                ((x * y) % 2 + (x * y) % 3) % 2 == 0 if mascara == 6 else
                ((x + y) % 2 + (x * y) % 3) % 2 == 0)
    indice, subindo, x = 0, True, tam - 1
    while x > 0:
        if x == 6: x -= 1
        ys = range(tam - 1, -1, -1) if subindo else range(tam)
        for y in ys:
            for dx in (0, -1):
                xx = x + dx
                if m[y][xx] is None:
                    bit = bits[indice] if indice < len(bits) else 0
                    indice += 1
                    m[y][xx] = bit ^ (1 if mascara_bit(xx, y) else 0)
        x -= 2; subindo = not subindo
    # Informacao de formato: nivel M (00) + mascara, BCH + mascara fixa.
    dados_fmt = mascara  # (00 << 3) | mascara
    resto = dados_fmt
    for _ in range(10):
        resto = (resto << 1) ^ (0x537 if resto >> 9 else 0)
    fmt = ((dados_fmt << 10) | (resto & 0x3FF)) ^ 0x5412
    fmt_bits = [(fmt >> (14 - i)) & 1 for i in range(15)]
    pos1 = [(8, 0), (8, 1), (8, 2), (8, 3), (8, 4), (8, 5), (8, 7),
            (8, 8), (7, 8), (5, 8), (4, 8), (3, 8), (2, 8), (1, 8), (0, 8)]
    pos2 = [(tam - 1, 8), (tam - 2, 8), (tam - 3, 8), (tam - 4, 8),
            (tam - 5, 8), (tam - 6, 8), (tam - 7, 8), (8, tam - 8),
            (8, tam - 7), (8, tam - 6), (8, tam - 5), (8, tam - 4),
            (8, tam - 3), (8, tam - 2), (8, tam - 1)]
    for (xx, yy), bit in zip(pos1, fmt_bits): m[yy][xx] = bit
    for (xx, yy), bit in zip(pos2, fmt_bits): m[yy][xx] = bit
    m[tam - 8][8] = 1
    return m

def _qr_penalidade(m):
    tam, pontos = len(m), 0
    linhas = m + [list(col) for col in zip(*m)]
    for linha in linhas:
        corrida, anterior = 1, linha[0]
        for v in linha[1:]:
            if v == anterior: corrida += 1
            else:
                if corrida >= 5: pontos += corrida - 2
                corrida, anterior = 1, v
        if corrida >= 5: pontos += corrida - 2
    for y in range(tam - 1):
        for x in range(tam - 1):
            if m[y][x] == m[y][x + 1] == m[y + 1][x] == m[y + 1][x + 1]:
                pontos += 3
    escuros = sum(sum(l) for l in m)
    pontos += abs(escuros * 100 // (tam * tam) - 50) // 5 * 10
    return pontos

def qr_matriz(texto):
    """Matriz do QR (1 = modulo escuro) com a melhor mascara.
    Unica fonte para o SVG da pagina e para o Canvas da janela
    nativa de pareamento -- um codificador so, sem duplicacao."""
    return min((_qr_matriz(texto, masc) for masc in range(8)),
               key=_qr_penalidade)

def gerar_pareamento_qr():
    """Codigo novo + URL que o QR carrega. Mesmas regras de sempre
    (uso unico, 5 minutos, limite de tentativas na confirmacao);
    quem chama e sempre o proprio PC (pagina local, bandeja ou
    janela nativa) -- nenhum token vai no QR."""
    codigo = novo_codigo_pareamento()
    return {"codigo": codigo,
            "url": f"http://{ip_local()}:{PORT}/?parear={codigo}",
            "endereco": f"http://{ip_local()}:{PORT}",
            "expira": time.time() + 300}

def qr_svg(texto, tamanho=264):
    """SVG do QR (fundo branco, zona de silencio de 4 modulos)."""
    matriz = qr_matriz(texto)
    tam = len(matriz)
    caminho = []
    for y, linha in enumerate(matriz):
        x = 0
        while x < tam:
            if linha[x]:
                fim = x
                while fim < tam and linha[fim]: fim += 1
                caminho.append(f"M{x + 4} {y + 4}h{fim - x}v1h{x - fim}z")
                x = fim
            else:
                x += 1
    lado = tam + 8
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{tamanho}" '
            f'height="{tamanho}" viewBox="0 0 {lado} {lado}" '
            f'role="img" aria-label="QR code de pareamento">'
            f'<rect width="{lado}" height="{lado}" fill="#fff"/>'
            f'<path d="{"".join(caminho)}" fill="#40342a"/></svg>')

# ---------- pagina ----------
PAGINA = r"""<!doctype html><html lang="pt-BR"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="manifest" href="/manifest.webmanifest">
<meta name="theme-color" content="#f3e7d3">
<meta name="mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="default">
<link rel="icon" href="/favicon.ico" sizes="16x16 32x32 48x48">
<link rel="icon" type="image/png" href="/icons/favicon-32.png" sizes="32x32">
<link rel="apple-touch-icon" href="/icons/apple-touch-icon.png">
<title>Omn9</title><script>
/* Tema: mare baixa (areia clara) e o padrao da identidade nova;
   a escolha guardada nesta chave vence (mare da noite = escuro). */
try{document.documentElement.dataset.tema=
localStorage.getItem('omn9-tema-mare')==='escuro'?'escuro':'claro'}
catch(_){document.documentElement.dataset.tema='claro'}
</script><style>
*{box-sizing:border-box;-webkit-user-select:none;user-select:none;-webkit-touch-callout:none;-webkit-tap-highlight-color:transparent}
html{scroll-behavior:smooth;background:#f3e7d3}
img,svg{-webkit-user-drag:none;user-drag:none;pointer-events:none}
input,textarea,select{-webkit-user-select:text;user-select:text}
/* ================================================================
   Sistema visual Omn9 — identidade "Mare baixa": areia quente clara
   como padrao, tinta marrom quente, verde-agua profundo, coral
   suave, ambar e vidro do mar. Teclas como pedras lisas organicas
   (border-radius assimetrico variado), paginas como conchas e
   pontinhos na areia. O tema escuro e a "mare da noite": mar
   profundo verde-azulado com texto de areia clara.
   Performance: zero blur de fundo,
   gradientes estaticos baratos, animacoes so com transform/opacity.
   ================================================================ */
:root{color-scheme:light;
--areia:#f3e7d3;--areia2:#ecdcc0;--areia-molhada:#e2cda9;
--concha:#fbf3df;--mar:#3f8f7d;--mar-profundo:#35705f;
--mar-claro:#7fc4ae;--vidro:#bfe0d2;--ambar:#e0a458;--coral:#e58a6e;
--bg:#f3e7d3;--sup:#fffaf0;--sup2:#f7efe0;--sup3:#efe0c4;
--linha:rgba(94,72,40,.16);--linha-forte:rgba(94,72,40,.38);
--texto:#40342a;--sec:#6f5f4f;--fraco:#77644d;
--raio:28px;--raio-tile:22px;
--sombra:0 14px 30px rgba(94,72,40,.18);
--ease:cubic-bezier(.34,1.3,.5,1)}
body{margin:0;color:var(--texto);min-height:100vh;overflow-x:hidden;
background-color:var(--bg);
font-family:"Segoe UI Rounded","Nunito","Quicksand",system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;
-webkit-font-smoothing:antialiased;text-rendering:optimizeLegibility}
/* Fundo fixo na janela: areia quente com a profundidade de uma agua
   rasa — brilho de ambar de um lado, vidro do mar do outro e os
   pontinhos na areia desvanecendo para baixo. Estatico, pintado uma
   vez, uniforme ate o fim da rolagem. */
body::before{content:"";position:fixed;inset:0;z-index:-1;pointer-events:none;
background:
radial-gradient(880px 500px at 88% -12%,rgba(224,164,88,.38),transparent 60%),
radial-gradient(820px 540px at -8% 26%,rgba(127,196,174,.38),transparent 62%),
radial-gradient(rgba(94,72,40,.10) 1px,transparent 1.4px),
linear-gradient(180deg,#f8efdb,var(--areia) 46%,var(--areia2) 100%);
background-size:auto,auto,26px 26px,auto}
/* ---------- cabecalho de produto ---------- */
header{display:flex;align-items:flex-end;gap:18px;flex-wrap:wrap;
max-width:1160px;margin:auto;padding:30px 28px 20px;position:relative}
header::after{content:"";position:absolute;left:28px;right:28px;bottom:0;height:1px;
background:linear-gradient(90deg,rgba(63,143,125,.4),rgba(229,138,110,.28),transparent 72%)}
.brand{display:flex;flex-direction:column;gap:7px}
header img.logo-img{display:block;height:56px;width:auto;max-width:min(300px,70vw);
object-fit:contain;object-position:left center}
.sub{color:var(--fraco);font-size:11.5px;font-weight:700;
letter-spacing:.16em;text-transform:uppercase}
main{padding:26px 28px 44px;max-width:1160px;margin:auto}
/* ---------- grade livre de 6 colunas ---------- */
.grade-wrap{position:relative}
.grid{display:grid;grid-template-columns:repeat(var(--cols,6),1fr);gap:18px;
grid-auto-rows:164px;position:relative;z-index:1}
.grid .card,.grid .edit-card{min-width:0}
.grid .nm{max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.card img,.edit-card img,.prog img{image-rendering:auto}
.grade-linhas{position:absolute;inset:0;display:grid;z-index:0;
grid-template-columns:repeat(var(--cols,6),1fr);gap:18px;grid-auto-rows:164px;pointer-events:none}
.grade-linhas i{border:1.5px dashed rgba(63,143,125,.17);border-radius:var(--raio);
background:rgba(63,143,125,.025)}
.alvo-celula{position:absolute;z-index:0;border-radius:var(--raio);pointer-events:none;
border:2px solid rgba(63,143,125,.9);background:rgba(63,143,125,.12);
opacity:0;transform-origin:top left;
transition:opacity .25s ease,transform .34s var(--ease)}
.alvo-celula.troca{border-color:rgba(224,164,88,.9);background:rgba(224,164,88,.12)}
.alvo-celula.invalido{border-color:rgba(201,95,66,.9);background:rgba(201,95,66,.11)}
.card{height:100%}
.tam-2x1{grid-column:span 2}
.tam-1x2{grid-row:span 2}
.tam-2x2{grid-column:span 2;grid-row:span 2}
/* ---------- superficie base (substitui o vidro generico) ---------- */
.glass{background:linear-gradient(180deg,var(--sup2),var(--sup));
border:1px solid var(--linha);
box-shadow:inset 0 1px 0 rgba(255,255,255,.06),var(--sombra)}
/* ---------- tecla de atalho: pedra lisa sobre a areia ----------
   Superficie de concha tingida pela cor do atalho, brilho de agua
   no topo e icone dentro de uma pedrinha da mesma cor. */
.card,.edit-card{position:relative;border-radius:var(--raio);
padding:24px 12px 20px;text-align:center;
display:flex;flex-direction:column;align-items:center;justify-content:center}
.card::before,.edit-card::before{content:"";position:absolute;top:-1px;
left:22%;right:22%;height:1px;border-radius:99px;opacity:.6;
background:linear-gradient(90deg,transparent,var(--c,var(--mar)),transparent);
transition:opacity .25s ease,left .3s var(--ease),right .3s var(--ease)}
.card{cursor:pointer;color:inherit;font:inherit;width:100%;
transition:transform .26s var(--ease),border-color .26s ease,box-shadow .26s ease}
.card:hover{transform:translateY(-3px);
border-color:color-mix(in srgb,var(--c,var(--mar)) 42%,transparent);
box-shadow:inset 0 1px 0 rgba(255,255,255,.65),0 18px 38px rgba(94,72,40,.24),
0 10px 30px color-mix(in srgb,var(--c,var(--mar)) 16%,transparent)}
.card:hover::before{opacity:1;left:14%;right:14%}
.card:active{transform:scale(.965)}
.card:focus-visible,button:focus-visible{outline:2px solid var(--mar);outline-offset:3px}
.card.executando{transform:scale(.965);
border-color:color-mix(in srgb,var(--c,var(--mar)) 75%,transparent);
box-shadow:inset 0 1px 0 rgba(255,255,255,.1),
0 0 0 2px color-mix(in srgb,var(--c,var(--mar)) 50%,transparent),var(--sombra)}
.card.executando::before{opacity:1;left:10%;right:10%}
.card .ic,.edit-card .ic{width:68px;height:68px;flex:none;
display:flex;align-items:center;justify-content:center;
border-radius:var(--raio-tile);
background:rgba(63,143,125,.09);
background:linear-gradient(155deg,
color-mix(in srgb,var(--c,var(--mar)) 27%,transparent),
color-mix(in srgb,var(--c,var(--mar)) 9%,transparent));
border:1px solid rgba(63,143,125,.2);
border-color:color-mix(in srgb,var(--c,var(--mar)) 34%,transparent);
box-shadow:inset 0 1px 0 rgba(255,255,255,.14)}
.card svg,.edit-card svg{width:36px;height:36px}
.card img,.edit-card img{width:46px;height:46px;object-fit:contain;border-radius:13px}
.card .nm,.edit-card .nm{margin-top:14px;font-weight:600;font-size:15px;
letter-spacing:.01em;color:var(--texto)}
.tam-2x2 .ic{width:104px;height:104px;border-radius:30px}
.tam-2x2 svg{width:58px;height:58px}
.tam-2x2 img{width:74px;height:74px;border-radius:20px}
.tam-2x2 .nm{font-size:18px;margin-top:16px}
.tam-1x2 .ic{width:84px;height:84px;border-radius:26px}
.tam-1x2 svg{width:46px;height:46px}
.tam-1x2 img{width:58px;height:58px}
/* Editor/reorganizar: cartao limpo, so icone e nome */
.edit-card{height:100%;
transition:transform .4s var(--ease),opacity .3s ease}
.reorganizando .edit-card{cursor:grab;touch-action:none;
outline:1.5px dashed rgba(63,143,125,.42);outline-offset:-1.5px}
.reorganizando .edit-card:active{cursor:grabbing}
/* Bordas de redimensionar, como janela */
.borda{position:absolute;z-index:3;touch-action:none}
.borda-dir{top:10px;right:-2px;bottom:26px;width:16px;cursor:ew-resize}
.borda-baixo{left:10px;right:26px;bottom:-2px;height:16px;cursor:ns-resize}
.borda-canto{right:-2px;bottom:-2px;width:26px;height:26px;cursor:nwse-resize}
.borda::after{content:"";position:absolute;background:rgba(63,143,125,0);
border-radius:99px;transition:background .22s ease}
.borda-dir::after{right:5px;top:38%;width:4px;height:24%}
.borda-baixo::after{bottom:5px;left:38%;height:4px;width:24%}
.borda-canto::after{right:5px;bottom:5px;width:9px;height:9px;
border-right:3px solid rgba(63,143,125,0);
border-bottom:3px solid rgba(63,143,125,0);border-radius:0 0 8px 0;background:none}
.edit-card:hover .borda::after{background:rgba(63,143,125,.55)}
.edit-card:hover .borda-canto::after{background:none;border-color:rgba(63,143,125,.75)}
.redimensionando{outline:2px solid var(--mar)!important;z-index:2}
.tam-chip{position:absolute;left:50%;bottom:10px;transform:translateX(-50%);z-index:4;
background:rgba(64,52,42,.94);border:1px solid var(--linha-forte);color:#fdf6e7;
border-radius:999px;padding:4px 12px;font-size:13px;font-weight:700;
pointer-events:none;white-space:nowrap}
.arrastando-fantasma{position:fixed;left:0;top:0;z-index:30;pointer-events:none;opacity:.97;
box-shadow:0 26px 54px rgba(94,72,40,.35);margin:0;will-change:transform;
transition:opacity .25s ease}
.arrastando-fantasma.soltando{transition:transform .42s var(--ease),opacity .3s ease}
.moldando{will-change:transform}
.arrastando-origem{opacity:.26;outline:2px dashed rgba(63,143,125,.65)!important}
/* ---------- botoes ---------- */
.bar{display:flex;gap:10px;flex-wrap:wrap;margin:6px 0 18px}
button,.btn{background:var(--sup2);border:1px solid var(--linha);
box-shadow:inset 0 1px 0 rgba(255,255,255,.06);color:var(--texto);
border-radius:14px;padding:11px 18px;cursor:pointer;font:inherit;
font-size:14px;font-weight:600;letter-spacing:.01em;
transition:transform .22s var(--ease),border-color .22s ease,background .22s ease}
button:hover{border-color:var(--linha-forte);background:var(--sup3)}
button:active{transform:scale(.96)}
.prim{background:linear-gradient(140deg,var(--mar-profundo),var(--mar));
color:#fdf6e7;font-weight:750;border-color:transparent;
box-shadow:inset 0 2px 3px rgba(255,255,255,.35),0 10px 22px rgba(63,110,95,.30)}
.prim:hover{background:linear-gradient(140deg,#2f7263,#4da38c)}
.perigo{background:linear-gradient(140deg,#d96f52,#b94a32);color:#fff7ec;
font-weight:750;border-color:transparent}
/* ---------- listas, formularios, passos ---------- */
.row{display:flex;align-items:center;gap:12px;border-radius:22px;
padding:13px 16px;margin-bottom:12px;flex-wrap:wrap}
.row .ic{width:46px;height:46px;flex:none;display:flex;align-items:center;
justify-content:center;border-radius:15px;background:rgba(63,143,125,.09);
border:1px solid var(--linha)}
.row svg{width:28px;height:28px}
.row img{width:34px;height:34px;object-fit:contain;border-radius:9px}
.row .grow{flex:1;min-width:140px}
.row small{color:var(--sec);display:block;margin-top:2px}
form.ed{border-radius:var(--raio);padding:24px;margin:18px 0}
form.ed h3{margin:0 0 4px;font-size:19px;letter-spacing:-.01em}
label{display:block;font-size:11.5px;font-weight:700;letter-spacing:.12em;
text-transform:uppercase;color:var(--fraco);margin:16px 0 7px}
input,select{width:100%;padding:13px 15px;border-radius:14px;
border:1px solid var(--linha);background:var(--sup);color:var(--texto);
font:inherit;outline:none;transition:border-color .22s ease,box-shadow .22s ease}
input::placeholder{color:var(--fraco)}
input:focus,select:focus{border-color:var(--mar);
box-shadow:0 0 0 3px rgba(63,143,125,.16)}
select option{background:var(--sup)}
.icons{display:flex;gap:9px;flex-wrap:wrap}
.icons button{width:52px;height:52px;padding:7px;border-radius:16px}
.icons button.sel{border-color:var(--mar);background:rgba(63,143,125,.16)}
.icons svg{width:30px;height:30px}
.icons img{width:32px;height:32px;object-fit:contain}
.passos{display:flex;align-items:center;gap:14px;margin:4px 0 8px;flex-wrap:wrap}
.passos h3{margin:0;font-size:21px;font-weight:750;letter-spacing:-.015em}
/* Rotulo de grupo com uma conchinha como marcador */
.grupo{display:flex;align-items:center;gap:9px;font-size:11.5px;font-weight:750;
letter-spacing:.16em;text-transform:uppercase;color:var(--fraco);margin:24px 2px 12px}
.grupo::before{content:"";width:15px;height:11px;flex:none;
border-radius:60% 40% 55% 45%/50% 60% 40% 50%;
background:linear-gradient(120deg,var(--mar),var(--mar-claro));
box-shadow:0 3px 7px rgba(63,143,125,.35)}
.grupo:first-of-type{margin-top:8px}
.progs .grupo{margin:16px 2px 2px}.progs .grupo:first-child{margin-top:2px}
.letra{font-size:13px;font-weight:750;color:var(--mar-profundo);margin:14px 2px 0}
.tipos{display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));
gap:14px;margin:16px 0}
.tipo{position:relative;border-radius:24px;padding:22px 18px;text-align:left;
cursor:pointer;color:inherit;font:inherit;width:100%;
transition:transform .26s var(--ease),border-color .26s ease}
.tipo::before{content:"";position:absolute;top:-1px;left:22%;right:22%;height:1px;
border-radius:99px;opacity:.55;
background:linear-gradient(90deg,transparent,var(--c,var(--mar)),transparent)}
.tipo:hover{transform:translateY(-3px);
border-color:color-mix(in srgb,var(--c,var(--mar)) 42%,transparent)}
.tipo:active{transform:scale(.97)}
.tipo .ic{width:54px;height:54px;display:flex;align-items:center;justify-content:center;
border-radius:18px;background:rgba(63,143,125,.09);
background:linear-gradient(155deg,
color-mix(in srgb,var(--c,var(--mar)) 27%,transparent),
color-mix(in srgb,var(--c,var(--mar)) 9%,transparent));
border:1px solid rgba(63,143,125,.2);
border-color:color-mix(in srgb,var(--c,var(--mar)) 34%,transparent)}
.tipo svg{width:30px;height:30px}
.tipo b{display:block;font-size:16px;font-weight:700;margin:14px 0 4px}
.tipo small{color:var(--sec);line-height:1.45}
.progs{display:flex;flex-direction:column;gap:9px;margin:14px 0;
max-height:52vh;overflow:auto;padding-right:2px}
.prog{display:flex;align-items:center;gap:14px;border-radius:18px;
padding:11px 15px;cursor:pointer;color:inherit;font:inherit;text-align:left;
width:100%;transition:transform .24s var(--ease),border-color .24s ease}
.prog:hover{border-color:var(--linha-forte)}
.prog:active{transform:scale(.98)}
.prog img{width:38px;height:38px;object-fit:contain;border-radius:10px;flex:none}
.prog .gen{width:38px;height:38px;flex:none;display:flex;align-items:center;
justify-content:center;color:var(--mar);border-radius:12px;
background:rgba(63,143,125,.09);border:1px solid var(--linha)}
.prog .gen svg{width:24px;height:24px}
.prog b{display:block;font-size:15px;font-weight:600}
.prog small{color:var(--sec)}
.chips{display:flex;gap:9px;flex-wrap:wrap;margin:12px 0}
.chips button{padding:11px 16px}
.chips button.sel{border-color:var(--mar);background:rgba(63,143,125,.16)}
.aviso-perigo{color:#b94a32;font-size:14px;margin:10px 0 0}
.erro{color:#b94a32;font-size:14px;margin:8px 0 0;min-height:18px}
details.avancado{margin:16px 0}
details.avancado summary{cursor:pointer;color:var(--sec);padding:8px 0;font-weight:600}
.previa{display:flex;gap:22px;align-items:flex-start;flex-wrap:wrap;margin:16px 0}
.previa .card{width:164px;flex:none;cursor:default;height:auto;min-height:164px}
.previa .card.tam-2x1{width:min(346px,82vw)}
.previa .card.tam-1x2{min-height:346px}
.previa .card.tam-2x2{width:min(346px,82vw);min-height:346px}
.previa .campos{flex:1;min-width:220px}
.cores{display:flex;gap:10px;flex-wrap:wrap;margin:6px 0}
.cores button{width:38px;height:38px;border-radius:13px;padding:0}
.cores button.sel{border-color:var(--texto);box-shadow:0 0 0 2px rgba(63,143,125,.75)}
/* ---------- menu, modal, toast: mesmo sistema ---------- */
#menu{position:fixed;z-index:40;width:236px;border-radius:20px;padding:8px;
background:linear-gradient(180deg,#fffaf0,#f7efe0);
border:1px solid rgba(63,143,125,.2);
box-shadow:inset 0 1px 0 rgba(255,255,255,.9),0 22px 50px rgba(94,72,40,.30);
opacity:0;transform:scale(.96);transform-origin:top left;pointer-events:none;
transition:opacity .22s ease,transform .24s var(--ease)}
#menu.aberto{opacity:1;transform:scale(1);pointer-events:auto}
#menu .menu-titulo{font-weight:700;font-size:14.5px;padding:9px 12px 7px;
white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
#menu button{display:flex;align-items:center;gap:10px;width:100%;text-align:left;
background:none;border:none;box-shadow:none;border-radius:12px;
padding:10px 12px;font-size:14.5px;font-weight:550}
#menu button:hover{background:rgba(63,143,125,.12)}
#menu button:active{transform:none}
#menu .menu-perigo{color:#b94a32}
#menu .menu-sep{height:1px;background:rgba(63,143,125,.14);margin:6px 8px}
#menu .menu-rotulo{font-size:11px;font-weight:700;letter-spacing:.14em;
text-transform:uppercase;color:var(--fraco);padding:9px 12px 5px}
#menu .menu-tams{display:flex;gap:6px;padding:2px 8px 8px}
#menu .menu-tams button{flex:1;justify-content:center;padding:8px 2px;
font-size:12.5px;background:rgba(63,143,125,.06);
border:1px solid var(--linha)}
#menu .menu-tams button.sel{border-color:var(--mar);
background:rgba(63,143,125,.18);font-weight:700}
#modal{position:fixed;inset:0;z-index:20;background:rgba(58,42,30,.45);
display:flex;align-items:center;justify-content:center;padding:20px;
opacity:0;pointer-events:none;transition:opacity .24s ease}
#modal.aberto{opacity:1;pointer-events:auto}
.modal-caixa{width:min(430px,100%);border-radius:var(--raio);padding:26px;
background:linear-gradient(180deg,#fffaf0,#f7efe0);
border:1px solid rgba(63,143,125,.2);
box-shadow:inset 0 1px 0 rgba(255,255,255,.9),0 24px 56px rgba(94,72,40,.32);
transform:scale(.96);transition:transform .28s var(--ease)}
#modal.aberto .modal-caixa{transform:scale(1)}
.modal-caixa h3{margin:0 0 9px;font-size:19px;font-weight:750;letter-spacing:-.01em}
.modal-caixa p{color:var(--sec);margin:0;line-height:1.55}
.modal-botoes{display:flex;gap:10px;justify-content:flex-end;
margin-top:22px;flex-wrap:wrap}
#toast{position:fixed;left:50%;bottom:26px;transform:translateX(-50%);z-index:9;
background:rgba(64,52,42,.97);color:#fdf6e7;border:1px solid var(--linha-forte);
box-shadow:0 14px 34px rgba(94,72,40,.35);padding:12px 20px;border-radius:999px;
font-size:14px;font-weight:600;opacity:0;transition:opacity .28s ease;
pointer-events:none}
/* ---------- predefinicoes por perfil ---------- */
.perfis{display:grid;grid-template-columns:repeat(auto-fit,minmax(300px,1fr));
gap:16px;margin:16px 0}
.perfil{position:relative;border-radius:var(--raio);padding:22px}
.perfil::before{content:"";position:absolute;top:-1px;left:18%;right:18%;
height:1px;border-radius:99px;opacity:.55;
background:linear-gradient(90deg,transparent,var(--mar),var(--coral),transparent)}
.perfil h4{margin:0 0 5px;font-size:17.5px;font-weight:750;letter-spacing:-.01em}
.perfil p{margin:0;color:var(--sec);font-size:13.5px;line-height:1.5}
.mini-grade{display:grid;grid-template-columns:repeat(6,1fr);gap:6px;
margin:16px 0;grid-auto-rows:54px}
.mini-grade .mini{border-radius:15px;
background:linear-gradient(180deg,var(--sup3),var(--sup2));
border:1px solid var(--linha);
display:flex;flex-direction:column;align-items:center;justify-content:center;
gap:3px;padding:4px 2px;min-width:0;overflow:hidden}
.mini-grade .mini svg{width:19px;height:19px}
.mini-grade .mini img{width:24px;height:24px;object-fit:contain;border-radius:6px}
.mini-grade .mini span{font-size:9.5px;font-weight:600;color:var(--sec);
max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.mini-grade .mini.fora{opacity:.36;border-style:dashed}
.perfil .entra{font-size:12.5px;color:var(--sec);line-height:1.55}
.perfil .fora-txt{font-size:12.5px;color:#b94a32;line-height:1.55;margin-top:4px}
.perfil .bar{margin:16px 0 0}
/* ---------- modo edicao inconfundivel ---------- */
body.modo-edicao::before{
background:
radial-gradient(880px 500px at 88% -12%,rgba(229,138,110,.42),transparent 60%),
radial-gradient(820px 540px at -8% 26%,rgba(224,164,88,.40),transparent 62%),
radial-gradient(rgba(160,90,50,.12) 1px,transparent 1.4px),
linear-gradient(180deg,#f6e3c8,#efd9b8 52%,#e6cfa6);
background-size:auto,auto,26px 26px,auto}
body.modo-edicao::after{content:"";position:fixed;left:0;right:0;top:0;
height:4px;z-index:50;pointer-events:none;
background:linear-gradient(90deg,var(--mar),var(--ambar),var(--coral))}
#modo-titulo{display:none;align-items:center;gap:10px;margin-top:8px;
font-size:22px;font-weight:800;letter-spacing:-.015em;color:var(--texto)}
#modo-titulo .selo{font-size:11px;font-weight:750;letter-spacing:.1em;
text-transform:uppercase;color:#4a2f1d;border-radius:999px;padding:4px 11px;
background:linear-gradient(135deg,var(--ambar),var(--coral))}
body.modo-edicao #modo-titulo{display:flex}
body.modo-edicao #btnEdit{background:linear-gradient(140deg,var(--mar-profundo),var(--mar));
color:#fdf6e7;font-weight:750;border-color:transparent}
@keyframes entra-modo{from{opacity:0;transform:translateY(10px)}
to{opacity:1;transform:none}}
.entra-modo{animation:entra-modo .38s var(--ease)}
/* ---------- telas estreitas: 6 colunas menores, posicao intacta ---------- */
@media(max-width:760px){.grid,.grade-linhas{gap:10px;grid-auto-rows:122px}
.card,.edit-card{padding:14px 4px 12px;border-radius:22px}
.card .ic,.edit-card .ic{width:48px;height:48px;border-radius:16px}
.card svg,.edit-card svg{width:26px;height:26px}
.card img,.edit-card img{width:33px;height:33px;border-radius:9px}
.card .nm,.edit-card .nm{font-size:12px;margin-top:9px}
.tam-2x2 .ic{width:74px;height:74px;border-radius:22px}
.tam-2x2 svg{width:42px;height:42px}
.tam-2x2 img{width:52px;height:52px}
.tam-2x2 .nm{font-size:15px}
.tam-1x2 .ic{width:60px;height:60px}
.tam-1x2 img{width:42px;height:42px}}
@media(max-width:560px){header{padding:22px 16px 16px}
header::after{left:16px;right:16px}
main{padding:20px 12px 34px}header img.logo-img{height:44px}}
.conexao{display:inline-flex;align-items:center;gap:7px;font-size:12px;font-weight:700;
color:var(--sec);border:1px solid var(--linha);border-radius:999px;padding:7px 12px;
background:rgba(255,251,240,.55)}
.conexao i{width:9px;height:9px;border-radius:50%;background:#4da38c;flex:none}
.conexao.reconectando i{background:#d99a45}
.conexao.sem i{background:#d96f52}
#aviso-conexao{display:none;margin:0 0 16px;padding:14px 16px;border-radius:18px;
border:1px solid rgba(201,95,66,.45);background:rgba(201,95,66,.10);
color:#7a2e1c;font-size:14px;line-height:1.55}
#aviso-conexao.aberto{display:block}
.boas-vindas{max-width:760px;margin:10px auto;padding:28px;border-radius:28px;text-align:left}
.boas-vindas h2{margin:0 0 8px;font-size:27px;letter-spacing:-.02em}
.boas-vindas p{color:var(--sec);line-height:1.6}
.tour-passos{display:grid;gap:10px;margin:18px 0}
.tour-passos div{padding:13px 15px;border-radius:16px;border:1px solid var(--linha);
background:rgba(255,251,240,.6);line-height:1.5;color:var(--sec)}
.tour-passos b{color:var(--texto)}
.codigo-pareamento{font-size:30px;letter-spacing:.35em;text-align:center;font-weight:800}
.aparelho-linha{display:flex;align-items:center;gap:12px;padding:12px 0;
border-bottom:1px solid var(--linha)}
.aparelho-linha .grow{flex:1;min-width:0}
.aparelho-linha small{color:var(--fraco);display:block}
/* ---------- editor enxuto: secoes proprias, sem parede de botoes ---------- */
#editor.em-form #editor-home{display:none}
.acoes-primarias{display:flex;gap:10px;flex-wrap:wrap;margin:6px 0 16px}
.acoes-primarias button{padding:14px 22px;font-size:15px;border-radius:16px;
display:inline-flex;align-items:center;gap:9px}
.acoes-primarias button svg{width:19px;height:19px;flex:none}
.acoes-primarias .btn-config{margin-left:auto}
.dica-curta{color:var(--fraco);font-size:13px;margin:14px 2px 0}
.grupo-titulo{color:var(--fraco);font-size:11.5px;font-weight:800;
letter-spacing:.14em;text-transform:uppercase;margin:26px 2px 10px}
#btnEdit{padding:9px 16px;border-radius:999px;font-size:13.5px;
display:inline-flex;align-items:center;gap:7px}
#btnEdit svg{width:15px;height:15px;flex:none}
header .bar{margin:0;align-items:center;flex-wrap:nowrap}
.conexao{padding:8px 4px}
body:not(.modo-edicao) .conexao.ok #conexao-txt{display:none}
.secao-linha .estado{color:var(--mar-profundo);font-weight:800;font-size:13.5px;flex:none}
.menu-secoes{display:grid;gap:10px;margin:6px 0 10px}
.secao-linha{display:flex;align-items:center;gap:14px;width:100%;
text-align:left;padding:16px 18px;border-radius:20px}
.secao-linha .ic{width:46px;height:46px;flex:none;display:flex;
align-items:center;justify-content:center;border-radius:15px;
background:rgba(63,143,125,.09);border:1px solid var(--linha);color:var(--mar)}
.secao-linha .ic svg{width:25px;height:25px}
.secao-linha .grow{flex:1;min-width:0}
.secao-linha b{display:block;font-size:15.5px;font-weight:700}
.secao-linha small{color:var(--sec);font-size:13px}
.secao-linha .seta{color:var(--fraco);font-size:20px;flex:none}
.linha-pagina{display:flex;align-items:center;gap:10px;flex-wrap:wrap;
padding:13px 16px;border-radius:18px;margin-bottom:10px}
.linha-pagina .grow{flex:1;min-width:120px;font-weight:700}
.linha-pagina.atual{border-color:rgba(63,143,125,.5)}
details.ver-atalhos{margin:12px 0 0}
details.ver-atalhos summary{cursor:pointer;color:var(--sec);
font-weight:600;padding:6px 0;font-size:13.5px}
/* ---------- paginas/abas + busca ---------- */
#ferramentas-painel{margin:0 0 16px}
.abas{display:flex;gap:8px;flex-wrap:nowrap;align-items:center;
overflow-x:auto;padding:2px 2px 6px;scrollbar-width:none;
-webkit-overflow-scrolling:touch;scroll-snap-type:x proximity}
.abas::-webkit-scrollbar{display:none}
.aba{border-radius:999px;padding:10px 18px;font-weight:700;flex:none;
scroll-snap-align:start;min-height:44px}
.aba.sel{background:linear-gradient(120deg,var(--mar-profundo),var(--mar));
color:#fdf6e7;border-color:transparent}
.busca-wrap{position:relative;max-width:420px;margin:0 0 12px}
.busca-wrap input{width:100%}
#busca-resultados{position:absolute;left:0;right:0;top:calc(100% + 6px);
z-index:40;background:var(--sup2);border:1px solid var(--linha-forte);
border-radius:18px;box-shadow:var(--sombra);overflow:hidden}
#busca-resultados button{display:flex;width:100%;align-items:center;gap:10px;
border:0;border-radius:0;background:transparent;text-align:left;padding:12px 14px}
#busca-resultados button:hover{background:rgba(63,143,125,.08)}
#busca-resultados small{color:var(--fraco);margin-left:auto}
#busca-resultados img,#busca-resultados svg{width:26px;height:26px;flex:none}
.card.destaque{outline:3px solid var(--mar);outline-offset:3px}
.aparelho-perms{display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin-top:8px}
.aparelho-perms label{display:inline-flex;gap:6px;align-items:center;
font-size:13px;color:var(--sec);margin:0}
.aparelho-perms select{width:auto;padding:8px 10px}
.quest-opcoes{display:grid;gap:10px;margin:16px 0}
.quest-opcoes label{display:flex;gap:10px;align-items:flex-start;
padding:13px 15px;border:1px solid var(--linha);border-radius:16px;
background:rgba(255,251,240,.6);color:var(--sec);line-height:1.5;margin:0}
.quest-opcoes input{width:auto;margin-top:3px}
/* ---------- acessibilidade: foco sempre visivel ---------- */
:focus-visible{outline:3px solid var(--mar);outline-offset:3px;
border-radius:8px}
.card:focus-visible,button:focus-visible{outline:3px solid var(--mar);
outline-offset:3px}
.edit-card:focus-visible{outline:3px solid var(--mar);outline-offset:3px}
/* ---------- boas-vindas no PC (primeira abertura do .exe) ---------- */
.endereco-grande{display:flex;gap:10px;align-items:center;flex-wrap:wrap;
margin:16px 0;padding:16px 18px;border-radius:18px;
border:1px solid var(--linha-forte);background:rgba(63,143,125,.08)}
.qr-caixa{display:flex;gap:20px;align-items:center;flex-wrap:wrap;
margin:16px 0}
.qr-caixa .qr-svg{background:#fff;border-radius:20px;padding:10px;
line-height:0;box-shadow:var(--sombra)}
.qr-caixa .qr-svg svg{width:min(240px,70vw);height:auto}
.qr-codigo{font-size:34px;font-weight:800;letter-spacing:.3em}
.endereco-grande code{font-size:clamp(19px,4.5vw,27px);font-weight:800;
letter-spacing:.01em;color:var(--texto);-webkit-user-select:text;
user-select:text;word-break:break-all}
#aviso-versao{display:none;margin:0 0 16px;padding:13px 16px;
border-radius:18px;border:1px solid var(--linha-forte);
background:rgba(63,143,125,.10);color:var(--texto);font-size:14px;
line-height:1.55}
#aviso-versao.aberto{display:flex;gap:12px;align-items:center;flex-wrap:wrap}
#aviso-versao a{color:var(--mar);font-weight:700}
#aviso-versao button{margin-left:auto;padding:7px 13px}
/* ================================================================
   Mare baixa — refinamento das formas (vale para os dois temas;
   a mare da noite, abaixo, so troca a luz). Pedras lisas com
   contorno proprio, conchas nas paginas, folha de papel no editor.
   ================================================================ */
.glass{background:linear-gradient(155deg,
color-mix(in srgb,var(--c,var(--mar)) 13%,#fffaf0),
color-mix(in srgb,var(--c,var(--mar)) 5%,#f7efe0));
box-shadow:inset 0 2px 3px rgba(255,255,255,.65),
inset 0 -6px 10px rgba(94,72,40,.08),var(--sombra)}
.card,.edit-card{border-radius:42px 34px 46px 36px}
.grid .card:nth-child(6n+2),.grid .edit-card:nth-child(6n+2),
.previa .card:nth-child(6n+2){border-radius:34px 46px 36px 48px}
.grid .card:nth-child(6n+3),.grid .edit-card:nth-child(6n+3){border-radius:46px 38px 34px 44px}
.grid .card:nth-child(6n+4),.grid .edit-card:nth-child(6n+4){border-radius:36px 48px 44px 34px}
.grid .card:nth-child(6n+5),.grid .edit-card:nth-child(6n+5){border-radius:48px 36px 40px 46px}
.grid .card:nth-child(6n),.grid .edit-card:nth-child(6n){border-radius:38px 44px 48px 36px}
.card .ic,.edit-card .ic,.tipo .ic,.row .ic,.secao-linha .ic{
border-radius:46% 54% 52% 48%/44% 48% 52% 56%;
box-shadow:inset 0 3px 4px rgba(255,255,255,.55),
inset 0 -5px 8px rgba(94,72,40,.12),0 7px 14px rgba(94,72,40,.14)}
.grid .card:nth-child(3n+2) .ic,.grid .edit-card:nth-child(3n+2) .ic{
border-radius:54% 46% 44% 56%/50% 56% 44% 50%}
.grid .card:nth-child(3n) .ic,.grid .edit-card:nth-child(3n) .ic{
border-radius:48% 52% 58% 42%/56% 44% 56% 44%}
button,.btn{border-radius:16px 20px 15px 22px;
box-shadow:inset 0 1px 0 rgba(255,255,255,.7)}
.prim,.perigo{border-radius:20px 24px 18px 26px}
#btnEdit{background:rgba(255,251,240,.78);color:var(--texto);
border-radius:999px 999px 999px 8px;
box-shadow:inset 0 1px 2px #fff,0 4px 10px rgba(94,72,40,.18)}
input,select{border-radius:16px 20px 15px 22px}
.row,.prog,.linha-pagina{border-radius:22px 26px 20px 28px}
.row:nth-child(even),.prog:nth-child(even),
.linha-pagina:nth-child(even){border-radius:26px 20px 28px 22px}
.tipo,.perfil{border-radius:26px 32px 24px 34px}
.tipo:nth-child(even),.perfil:nth-child(even){border-radius:32px 24px 34px 26px}
form.ed,.boas-vindas{border-radius:30px 36px 28px 38px}
.secao-linha{border-radius:22px 26px 20px 28px}
.menu-secoes .secao-linha:nth-child(even){border-radius:26px 20px 28px 22px}
#menu{border-radius:22px 26px 20px 28px}
.modal-caixa{border-radius:28px 34px 26px 36px}
#busca-resultados{border-radius:20px 24px 18px 26px}
.icons button{border-radius:46% 54% 52% 48%/44% 48% 52% 56%}
.cores button{border-radius:46% 54% 52% 48%/44% 48% 52% 56%}
.chips button{border-radius:999px 999px 999px 10px}
.mini-grade .mini{border-radius:16px 19px 15px 20px;
background:linear-gradient(155deg,
color-mix(in srgb,var(--c,var(--mar)) 18%,#fffaf0),
color-mix(in srgb,var(--c,var(--mar)) 7%,#f7efe0))}
.mini-grade .mini:nth-child(even){border-radius:19px 15px 20px 16px}
.tour-passos div,.quest-opcoes label{border-radius:18px 22px 16px 24px}
.tour-passos div:nth-child(even){border-radius:22px 16px 24px 18px}
.conexao{background:rgba(255,251,240,.6)}
.conexao i{background:var(--mar);box-shadow:0 0 0 4px rgba(63,143,125,.18)}
.conexao.reconectando i{background:var(--ambar);
box-shadow:0 0 0 4px rgba(224,164,88,.22)}
.conexao.sem i{background:#d96f52;box-shadow:0 0 0 4px rgba(217,111,82,.2)}
/* paginas como conchas na areia: pontinho organico antes do nome */
.aba{position:relative;padding-left:36px;
background:rgba(255,251,240,.72);border-radius:999px 999px 999px 10px}
.aba::before{content:"";position:absolute;left:14px;top:50%;
width:14px;height:11px;transform:translateY(-50%);
border-radius:60% 40% 55% 45%/50% 60% 40% 50%;
background:rgba(94,72,40,.22)}
.aba.sel::before{background:linear-gradient(120deg,var(--ambar),var(--coral));
box-shadow:0 3px 7px rgba(180,110,60,.4)}
.qr-caixa .qr-svg{border-radius:24px 28px 22px 30px;
box-shadow:inset 0 2px 3px rgba(255,255,255,.8),var(--sombra)}
.endereco-grande{background:rgba(191,224,210,.35);
border-radius:20px 24px 18px 26px}
#aviso-versao{background:rgba(224,164,88,.18);
border-color:rgba(224,164,88,.55);border-radius:20px 24px 18px 26px}
#aviso-versao a{color:var(--mar-profundo)}
.card.destaque{outline-color:var(--coral)}
/* ---------- mare da noite (tema escuro) ---------- */
html[data-tema="escuro"]{color-scheme:dark;background:#0f2729;
--bg:#0f2729;--sup:#173331;--sup2:#1c3d3a;--sup3:#26504a;
--linha:rgba(191,224,210,.16);--linha-forte:rgba(191,224,210,.38);
--mar:#7fc4ae;--mar-profundo:#35705f;--coral:#eda184;--ambar:#eec27f;
--texto:#f3e7d3;--sec:#cdbfa8;--fraco:#a8b8ab;
--sombra:0 14px 30px rgba(0,0,0,.38)}
html[data-tema="escuro"] body::before{background:
radial-gradient(880px 500px at 88% -12%,rgba(224,164,88,.16),transparent 60%),
radial-gradient(820px 540px at -8% 26%,rgba(63,143,125,.30),transparent 62%),
radial-gradient(rgba(191,224,210,.07) 1px,transparent 1.4px),
linear-gradient(180deg,#143331,#0f2729 58%,#0c2126);
background-size:auto,auto,26px 26px,auto}
html[data-tema="escuro"] body.modo-edicao::before{background:
radial-gradient(880px 500px at 88% -12%,rgba(229,138,110,.20),transparent 60%),
radial-gradient(820px 540px at -8% 26%,rgba(224,164,88,.14),transparent 62%),
radial-gradient(rgba(238,194,127,.08) 1px,transparent 1.4px),
linear-gradient(180deg,#17322e,#102825 58%,#0d201f);
background-size:auto,auto,26px 26px,auto}
html[data-tema="escuro"] .glass{background:linear-gradient(155deg,
color-mix(in srgb,var(--c,var(--mar)) 15%,#1e423d),
color-mix(in srgb,var(--c,var(--mar)) 6%,#173331));
box-shadow:inset 0 2px 3px rgba(255,255,255,.08),
inset 0 -6px 10px rgba(0,0,0,.18),var(--sombra)}
html[data-tema="escuro"] button,html[data-tema="escuro"] .btn{
box-shadow:inset 0 1px 0 rgba(255,255,255,.07)}
html[data-tema="escuro"] #btnEdit{background:rgba(243,231,211,.08);
box-shadow:inset 0 1px 0 rgba(255,255,255,.08)}
html[data-tema="escuro"] body.modo-edicao #btnEdit{
background:linear-gradient(140deg,var(--mar-profundo),#3f8f7d)}
html[data-tema="escuro"] input,html[data-tema="escuro"] select{
background:#122b2a}
html[data-tema="escuro"] select option{background:#1c3d3a}
html[data-tema="escuro"] #menu,html[data-tema="escuro"] .modal-caixa{
background:linear-gradient(180deg,#1e423d,#173331);
border-color:rgba(191,224,210,.2);
box-shadow:inset 0 1px 0 rgba(255,255,255,.08),0 22px 50px rgba(0,0,0,.5)}
html[data-tema="escuro"] #menu button:hover{background:rgba(191,224,210,.12)}
html[data-tema="escuro"] #modal{background:rgba(4,18,18,.62)}
html[data-tema="escuro"] #toast{background:rgba(243,231,211,.97);color:#40342a}
html[data-tema="escuro"] .tam-chip{background:rgba(243,231,211,.95);color:#40342a}
html[data-tema="escuro"] .aba{background:rgba(243,231,211,.07)}
html[data-tema="escuro"] .aba::before{background:rgba(243,231,211,.28)}
html[data-tema="escuro"] .aba.sel{background:linear-gradient(120deg,#35705f,#3f8f7d)}
html[data-tema="escuro"] .conexao,
html[data-tema="escuro"] .tour-passos div,
html[data-tema="escuro"] .quest-opcoes label{background:rgba(255,255,255,.04)}
html[data-tema="escuro"] .mini-grade .mini{background:linear-gradient(155deg,
color-mix(in srgb,var(--c,var(--mar)) 20%,#1e423d),
color-mix(in srgb,var(--c,var(--mar)) 8%,#173331))}
html[data-tema="escuro"] .aviso-perigo,html[data-tema="escuro"] .erro,
html[data-tema="escuro"] .perfil .fora-txt,
html[data-tema="escuro"] #menu .menu-perigo{color:#eda184}
html[data-tema="escuro"] #aviso-conexao{color:#f6cdbb;
background:rgba(229,138,110,.12)}
html[data-tema="escuro"] .endereco-grande{background:rgba(191,224,210,.08)}
html[data-tema="escuro"] #aviso-versao{background:rgba(224,164,88,.13)}
html[data-tema="escuro"] #aviso-versao a{color:var(--ambar)}
html[data-tema="escuro"] .cores button.sel{border-color:#f3e7d3}
html[data-tema="escuro"] .letra,
html[data-tema="escuro"] .secao-linha .estado{color:var(--mar)}
/* a logo nova e tinta sobre areia: na mare da noite ela ganha um
   fundinho de areia suave para continuar legivel, sem depender das
   dimensoes do arquivo servido em /logo.png */
html[data-tema="escuro"] header img.logo-img{background:#f3e7d3;
padding:6px 12px;border-radius:18px 22px 16px 24px;
box-shadow:0 6px 16px rgba(0,0,0,.3)}
@media(prefers-reduced-motion:reduce){*{transition:none!important;
animation:none!important}}
</style></head><body>
<header><div class="brand"><img class="logo-img" src="/logo.png" alt="Omn9" onerror="this.onerror=null;this.src='/logo.webp'"><div class="sub" id="sub" hidden>Toque para executar no PC</div><div id="modo-titulo"><span id="modo-nome">Editar</span><span class="selo">Modo edição</span></div></div>
<div style="margin-left:auto" class="bar"><span class="conexao ok" id="conexao" role="status" aria-label="Estado da conexão com o PC"><i></i><span id="conexao-txt">Conectado</span></span><button id="btnEdit" aria-label="Editar atalhos"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z"/></svg>Editar</button></div></header>
<main><div id="aviso-versao" role="status"></div><div id="aviso-conexao" role="alert"></div>
<div id="ferramentas-painel" hidden>
<div class="abas" id="abas-painel" role="tablist" aria-label="Páginas de atalhos"></div></div>
<section id="painel"><div class="grid" id="grid"></div></section>
<section id="editor" hidden></section></main>
<div id="toast" role="status" aria-live="polite"></div>
<div id="modal"><div class="modal-caixa" id="modal-caixa" role="dialog"
aria-modal="true" aria-label="Janela do Omn9"></div></div>
<div id="menu" role="menu" aria-label="Menu do atalho"></div>
<script>
document.addEventListener('selectstart',e=>{if(!e.target.closest('input,textarea,select'))e.preventDefault()});
document.addEventListener('dragstart',e=>e.preventDefault());
const ICONES={
routes:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="6" cy="19" r="3"/><circle cx="18" cy="5" r="3"/><path d="M9 19h6a3 3 0 0 0 0-6H9a3 3 0 0 1 0-6h1"/></svg>',
volup:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 5 6 9H2v6h4l5 4z" fill="currentColor"/><path d="M15.5 8.5a5 5 0 0 1 0 7"/><path d="M18.5 5.5a9 9 0 0 1 0 13"/></svg>',
voldown:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 5 6 9H2v6h4l5 4z" fill="currentColor"/><path d="M15.5 8.5a5 5 0 0 1 0 7"/></svg>',
mute:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 5 6 9H2v6h4l5 4z" fill="currentColor"/><line x1="23" y1="9" x2="17" y2="15"/><line x1="17" y1="9" x2="23" y2="15"/></svg>',
camera:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z"/><circle cx="12" cy="13" r="4"/></svg>',
gauge:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 20a8 8 0 1 1 8-8"/><path d="M12 12l4-4"/><circle cx="12" cy="12" r="1.5" fill="currentColor"/></svg>',
terminal:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="4 17 10 11 4 5"/><line x1="12" y1="19" x2="20" y2="19"/></svg>',
folder:'<svg viewBox="0 0 24 24" fill="currentColor" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/></svg>',
lock:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="3" y="11" width="18" height="11" rx="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>',
globe:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="12" cy="12" r="10"/><path d="M2 12h20M12 2a15 15 0 0 1 0 20 15 15 0 0 1 0-20z"/></svg>',
play:'<svg viewBox="0 0 24 24" fill="currentColor"><polygon points="6 3 20 12 6 21"/></svg>',
music:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/></svg>',
game:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="2" y="7" width="20" height="11" rx="5"/><path d="M7 11v4M5 13h4"/><circle cx="16" cy="11.5" r=".8" fill="currentColor"/><circle cx="18.5" cy="14" r=".8" fill="currentColor"/></svg>',
code:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="16 18 22 12 16 6"/><polyline points="8 6 2 12 8 18"/></svg>',
grid:'<svg viewBox="0 0 24 24" fill="currentColor"><rect x="3" y="3" width="7" height="7" rx="2"/><rect x="14" y="3" width="7" height="7" rx="2"/><rect x="3" y="14" width="7" height="7" rx="2"/><rect x="14" y="14" width="7" height="7" rx="2"/></svg>',
star:'<svg viewBox="0 0 24 24" fill="currentColor"><polygon points="12 2 15 9 22 9.3 16.7 14 18.5 21 12 17 5.5 21 7.3 14 2 9.3 9 9"/></svg>',
power:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 2v10"/><path d="M18.4 6.6a8 8 0 1 1-12.8 0"/></svg>',
key:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="2" y="6" width="20" height="12" rx="2"/><path d="M6 10h.01M10 10h.01M14 10h.01M18 10h.01M7 14h10"/></svg>',
pause:'<svg viewBox="0 0 24 24" fill="currentColor"><rect x="5" y="4" width="5" height="16" rx="1"/><rect x="14" y="4" width="5" height="16" rx="1"/></svg>',
next:'<svg viewBox="0 0 24 24" fill="currentColor"><polygon points="5 4 15 12 5 20"/><rect x="16" y="4" width="4" height="16" rx="1"/></svg>',
prev:'<svg viewBox="0 0 24 24" fill="currentColor"><polygon points="19 4 9 12 19 20"/><rect x="4" y="4" width="4" height="16" rx="1"/></svg>',
stop:'<svg viewBox="0 0 24 24" fill="currentColor"><rect x="5" y="5" width="14" height="14" rx="2"/></svg>',
sun:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="4" fill="currentColor"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>',
monitor:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="2" y="3" width="20" height="14" rx="2"/><path d="M8 21h8M12 17v4"/></svg>',
wifi:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0"/><circle cx="12" cy="19.5" r="1.2" fill="currentColor"/></svg>',
bluetooth:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M6.5 6.5 17.5 17.5 12 23V1l5.5 5.5L6.5 17.5"/></svg>',
gear:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="3.2"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M19.1 4.9 17 7M7 17l-2.1 2.1"/></svg>',
trash:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 6h18M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6M10 11v6M14 11v6"/></svg>',
download:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3v12M6 10l6 6 6-6M4 21h16"/></svg>',
image:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><rect x="3" y="3" width="18" height="18" rx="2"/><circle cx="8.5" cy="8.5" r="1.5" fill="currentColor"/><path d="M21 15l-5-5L5 21"/></svg>',
video:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><rect x="2" y="5" width="14" height="14" rx="2"/><path d="M16 10l6-3v10l-6-3" fill="currentColor"/></svg>',
desktop:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><rect x="3" y="4" width="18" height="13" rx="2"/><path d="M3 13l5-4 4 3 3-2 6 4" stroke-linecap="round"/></svg>',
calc:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="5" y="2" width="14" height="20" rx="2"/><path d="M8 6h8M8.5 11h.01M12 11h.01M15.5 11h.01M8.5 15h.01M12 15h.01M15.5 15h.01"/></svg>',
note:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6M9 13h6M9 17h6"/></svg>',
brush:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18.4 2.6a2.1 2.1 0 0 1 3 3L12 15l-4 1 1-4z"/><path d="M5 19c-1.5 0-2.5 1-2.5 2.5C4 21.5 6 20 6.5 18.5"/></svg>',
clock:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
clipboard:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="4" width="12" height="17" rx="2"/><path d="M9 4a3 3 0 0 1 6 0M9 11h6M9 15h4"/></svg>',
smile:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="9"/><path d="M8 14s1.5 2 4 2 4-2 4-2"/><circle cx="9" cy="9.5" r=".8" fill="currentColor"/><circle cx="15" cy="9.5" r=".8" fill="currentColor"/></svg>',
moon:'<svg viewBox="0 0 24 24" fill="currentColor"><path d="M21 12.8A9 9 0 1 1 11.2 3 7 7 0 0 0 21 12.8z"/></svg>',
refresh:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 12a9 9 0 1 1-2.6-6.4M21 3v6h-6"/></svg>',
logout:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4M16 17l5-5-5-5M21 12H9"/></svg>',
layers:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><path d="M12 2 2 8l10 6 10-6z"/><path d="M2 14l10 6 10-6"/></svg>',
x:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><path d="M5 5l14 14M19 5L5 19"/></svg>',
swap:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M7 4 3 8l4 4M3 8h14M17 12l4 4-4 4M21 16H7"/></svg>',
search:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="M21 21l-4.3-4.3"/></svg>',
update:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3v10M7 8l5-5 5 5"/><path d="M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/></svg>'};
const TIPOS={programa:'Programa do PC',site:'Site',tecla:'Tecla / combinação',volume_mais:'Volume +',
volume_menos:'Volume -',mudo:'Mudo',captura:'Captura de tela',bloquear:'Bloquear PC',pasta:'Pasta/arquivo',
comando:'Comando personalizado',funcao:'Função pronta'};
/* Catálogo de funções prontas por grupo: [chave, nome, ícone, cor, perigo?]
   As chaves são as mesmas de FUNCOES_EXEC no servidor. perigo=1 pede
   confirmação na página antes de executar. */
const FUNCOES=[
['Som e mídia',[
['volume_mais','Volume +','volup','#3f8f7d'],['volume_menos','Volume -','voldown','#3f8f7d'],
['mudo','Mudo','mute','#d97f57'],['play_pause','Play / Pausar','pause','#4da38c'],
['faixa_seguinte','Próxima faixa','next','#4da38c'],['faixa_anterior','Faixa anterior','prev','#4da38c'],
['parar_midia','Parar mídia','stop','#d97f57']]],
['Tela',[
['brilho_mais','Brilho +','sun','#d99a45'],['brilho_menos','Brilho -','sun','#8a7762'],
['captura','Captura de tela','camera','#d99a45'],
['ferramenta_captura','Ferramenta de Captura','camera','#d99a45'],
['game_bar','Barra de Jogos','game','#4da38c'],['projetar','Projetar / segunda tela','monitor','#3f8f7d'],
['lupa','Lupa','search','#3f8f7d'],['teclado_virtual','Teclado virtual','key','#d99a45']]],
['Janelas',[
['area_trabalho','Mostrar área de trabalho','desktop','#3f8f7d'],
['visao_tarefas','Visão de tarefas','layers','#d99a45'],
['alternar_janela','Alternar janela','swap','#3f8f7d'],
['fechar_janela','Fechar janela','x','#d96f52'],
['minimizar_tudo','Minimizar tudo','monitor','#8a7762'],
['restaurar_janelas','Restaurar janelas','monitor','#4da38c'],
['encaixar_esquerda','Encaixar à esquerda','grid','#3f8f7d'],
['encaixar_direita','Encaixar à direita','grid','#3f8f7d'],
['maximizar','Maximizar janela','monitor','#4da38c'],
['minimizar','Minimizar janela','monitor','#8a7762'],
['novo_desktop','Nova área de trabalho','desktop','#d99a45'],
['desktop_anterior','Área anterior','prev','#3f8f7d'],
['desktop_seguinte','Próxima área','next','#3f8f7d']]],
['Arquivos e pastas',[
['explorador','Explorador de Arquivos','folder','#d99a45'],
['downloads','Downloads','download','#35705f'],['documentos','Documentos','folder','#d99a45'],
['imagens','Imagens','image','#4da38c'],['videos','Vídeos','video','#e58a6e'],
['musicas','Músicas','music','#d99a45'],['pasta_desktop','Área de Trabalho (pasta)','desktop','#3f8f7d'],
['este_computador','Este Computador','monitor','#3f8f7d'],['lixeira','Lixeira','trash','#8a7762'],
['esvaziar_lixeira','Esvaziar Lixeira','trash','#d96f52',1]]],
['Sistema e ferramentas',[
['configuracoes','Configurações','gear','#8a7762'],['wifi','Wi-Fi','wifi','#35705f'],
['bluetooth','Bluetooth','bluetooth','#3f8f7d'],['som_config','Som (configurações)','volup','#3f8f7d'],
['tela_config','Tela (configurações)','monitor','#3f8f7d'],
['atualizacoes','Windows Update','update','#4da38c'],
['gerenciador_tarefas','Gerenciador de Tarefas','gauge','#d99a45'],
['painel_controle','Painel de Controle','gear','#d99a45'],
['terminal','Terminal (PowerShell)','terminal','#4da38c'],['prompt','Prompt de Comando','terminal','#8a7762'],
['calculadora','Calculadora','calc','#d99a45'],['bloco_notas','Bloco de Notas','note','#a98a63'],
['paint','Paint','brush','#e58a6e'],['relogio','Relógio','clock','#3f8f7d'],
['emoji','Emojis','smile','#d99a45'],['area_transferencia','Área de transferência','clipboard','#d99a45']]],
['Energia',[
['bloquear','Bloquear PC','lock','#d96f52'],['suspender','Suspender','moon','#d99a45',1],
['hibernar','Hibernar','moon','#d97f57',1],['sair','Sair da conta','logout','#d99a45',1],
['reiniciar','Reiniciar','refresh','#d99a45',1],['desligar','Desligar','power','#d96f52',1]]]];
const FUNCAO_POR_CHAVE={};FUNCOES.forEach(g=>g[1].forEach(f=>FUNCAO_POR_CHAVE[f[0]]=f));
const LEGADO_FUNCAO={volume_mais:1,volume_menos:1,mudo:1,captura:1,bloquear:1};
const PRESETS_TECLA=[['Copiar','ctrl+c'],['Colar','ctrl+v'],['Recortar','ctrl+x'],['Desfazer','ctrl+z'],
['Salvar','ctrl+s'],['Buscar','ctrl+f'],['Captura de tela','win+shift+s'],['Área de trabalho','win+d'],
['Fechar janela','alt+f4'],['Alternar janela','alt+tab']];
const CORES=['#3f8f7d','#7fc4ae','#e0a458','#e58a6e','#35705f','#c85f42','#bfe0d2','#a98a63'];
let cfg={atalhos:[],paginas:[{id:'principal',nome:'Principal'}]},editando=null,fluxo=null,programasCache=null,filtroCat='todos';
let reorganizando=false,suprimirCliqueAte=0;
const $=s=>document.querySelector(s);
const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
function toast(m){const t=$('#toast');t.textContent=m;t.style.opacity=1;setTimeout(()=>t.style.opacity=0,2400)}
/* Tema: mare baixa (areia, padrao) ou mare da noite; guardado
   neste aparelho. A chave nova faz a identidade nova aparecer
   para todos na 1.5, sem apagar a escolha antiga. */
function aplicarTema(t){document.documentElement.dataset.tema=t;
try{localStorage.setItem('omn9-tema-mare',t)}catch(_){}
}
function alternarTema(){aplicarTema(
document.documentElement.dataset.tema==='claro'?'escuro':'claro')}
aplicarTema(document.documentElement.dataset.tema||'claro');
/* Atualizacao automatica: o servidor consulta as Releases e avisa
   aqui; "Atualizar agora" aplica por cima, preservando tudo. */
const partesVersao=v=>String(v||'0').split('.').map(n=>parseInt(n)||0);
function verificarVersaoNova(){
const a=estadoServidor.atualizacao;const el=$('#aviso-versao');
if(!el)return;
if(!a||!a.disponivel||a.silenciada){el.classList.remove('aberto');return}
el.innerHTML=`<span><b>Omn9 ${esc(a.versao)} disponível</b> `+
`(você está na ${esc(a.versaoAtual)}). Atualiza por cima, `+
`sem perder atalhos nem aparelhos.</span>`+
(a.podeAplicar
?`<button id="btn-atualizar-agora">Atualizar agora</button>`
:`<a href="${esc(a.urlPagina)}" target="_blank" rel="noopener">Baixar</a>`)+
`<button aria-label="Deixar para depois" `+
`onclick="ignorarVersao('${esc(a.versao)}')">Depois</button>`;
el.classList.add('aberto');
const b=$('#btn-atualizar-agora');
if(b)b.onclick=async()=>{b.disabled=true;b.textContent='Baixando…';
const mostrarEtapa=(txt,pct)=>{el.innerHTML=
`<span style="flex:1 1 220px"><b>${esc(txt)}</b>`+
(pct!=null?`<span style="display:block;height:8px;margin-top:8px;`+
`border-radius:99px;background:rgba(63,143,125,.18);overflow:hidden">`+
`<span style="display:block;height:100%;width:${pct}%;`+
`border-radius:99px;background:linear-gradient(90deg,#3f8f7d,#e0a458);`+
`transition:width .3s ease"></span></span>`:'')+`</span>`};
mostrarEtapa('Baixando a nova versão…',0);
try{const r=await fetch('/api/atualizacao/aplicar',{method:'POST',
headers:{'Content-Type':'application/json',...cabecalhos()},body:'{}'});
const d=await r.json().catch(()=>({}));
if(!r.ok){mostrarEtapa(d.erro||'Não consegui atualizar agora. '+
'Tente de novo pelo painel.',null);
const voltar=document.createElement('button');
voltar.textContent='Tentar de novo';
voltar.onclick=()=>verificarVersaoNova();el.appendChild(voltar);return}
const acompanhar=async()=>{
try{const e=await (await fetch('/api/atualizacao/estado',
{method:'POST',headers:{'Content-Type':'application/json',
...cabecalhos()},body:'{}'})).json();
if(e.etapa==='erro'){mostrarEtapa(e.erro||e.mensagem||
'A atualização não foi aplicada.',null);return}
mostrarEtapa(e.mensagem||'Atualizando o Omn9…',e.progresso);
if(e.etapa==='reiniciando'){aguardarReinicio();return}
setTimeout(acompanhar,600)}
catch(_){aguardarReinicio()}};
const aguardarReinicio=async()=>{
mostrarEtapa('Reiniciando o Omn9 já atualizado…',100);
for(let i=0;i<40;i++){
await new Promise(res=>setTimeout(res,1000));
try{const e=await (await fetch('/api/estado',
{headers:cabecalhos()})).json();
if(e.versao&&e.versao!==a.versaoAtual){
mostrarEtapa('Omn9 atualizado para a versão '+e.versao+' ✓',100);
setTimeout(()=>location.reload(),900);return}}catch(_){}}
mostrarEtapa('O Omn9 está reiniciando. Se não voltar em instantes, '+
'feche e abra o programa no PC; seus atalhos e pareamento ficam.',null)};
acompanhar()}
catch(_){mostrarEtapa('Não consegui falar com o PC para atualizar. '+
'Confira se o Omn9 está aberto nele e tente de novo.',null)}}}
async function ignorarVersao(v){
try{await fetch('/api/atualizacao/silenciar',{method:'POST',
headers:{'Content-Type':'application/json',...cabecalhos()},
body:JSON.stringify({versao:v})})}catch(_){}
const el=$('#aviso-versao');if(el)el.classList.remove('aberto')}
function iconeGradeFalhou(img){const s=document.createElement('span');
s.style.color='#3f8f7d';s.innerHTML=ICONES.grid;img.replaceWith(s)}
const corSegura=c=>/^#[0-9a-fA-F]{3,8}$/.test(c||'')?c:'#3f8f7d';
function iconeHTML(a){if((a.icone||'').startsWith('img:'))return `<img src="/icons/${a.icone.slice(4).split('/').map(encodeURIComponent).join('/')}${sufixoAuth()}" alt="" onerror="iconeGradeFalhou(this)">`;
return `<span style="color:${corSegura(a.cor)}">${ICONES[a.icone]||ICONES.grid}</span>`}
let estadoServidor={pareado:false,local:false,primeiroUso:false};
async function carregar(){
await parearPelaURL();
try{const r=await fetch('/api/config',{headers:cabecalhos()});
if(r.status===401){cfg={atalhos:[],paginas:cfg.paginas};desenhar();mostrarPareamento();return}
cfg=await r.json();desenhar();
if(new URLSearchParams(location.search).has('aparelhos')){
history.replaceState(null,'',location.pathname);
if(estadoServidor.local||estadoServidor.podeEditar!==false){
abrirAparelhos();return}}
const querBoasVindas=new URLSearchParams(location.search).has('boasvindas');
if(estadoServidor.local&&(cfg.primeiroUso||querBoasVindas||
estadoServidor.aparelhos===0))mostrarBoasVindasPC();
else if(cfg.primeiroUso)mostrarBoasVindas()}
catch(e){marcarConexao('sem')}}
async function recarregarTudo(){await verificarEstado();await carregar()}
const classeTam=a=>['2x1','1x2','2x2'].includes(a.tamanho)?' tam-'+a.tamanho:'';
/* Grade logica de 6 colunas, posicao livre com buracos preservados.
   Colunas adaptaveis: a posicao GUARDADA e sempre a logica (6 colunas);
   a EXIBICAO reflui conforme a largura -- celular 3, tablet em pe 4,
   tablet deitado/monitor 6. Em 6 colunas ve-se a posicao exata com
   buracos; em menos, os atalhos sao empacotados em ordem de leitura
   (linha, coluna) preservando tamanho e ordem, sem tocar no guardado.
   Reorganizar em tela estreita muda a ORDEM e regrava a grade logica
   empacotada; em tela larga, posicao livre exata como sempre. */
function colunasTela(){const w=innerWidth;
return w<560?3:w<900?4:6}
let COLUNAS=colunasTela();
function aplicarColunas(){COLUNAS=colunasTela();
document.documentElement.style.setProperty('--cols',COLUNAS)}
aplicarColunas();
let timerResizeCols=null;
addEventListener('resize',()=>{clearTimeout(timerResizeCols);
timerResizeCols=setTimeout(()=>{const antes=COLUNAS;aplicarColunas();
if(COLUNAS!==antes){desenhar();
if(!$('#editor').hidden&&!fluxo)desenharEditor()}},180)});
const dims=a=>(a.tamanho||'1x1').split('x').map(Number);
/* ---- paginas (abas) ---- */
let paginaAtual=localStorage.getItem('omn9-pagina')||'principal';
function paginas(){if(!Array.isArray(cfg.paginas)||!cfg.paginas.length)
cfg.paginas=[{id:'principal',nome:'Principal'}];return cfg.paginas}
function garantirPaginaAtual(){if(!paginas().some(p=>p.id===paginaAtual))
paginaAtual=paginas()[0].id}
function atalhosPagina(pg=paginaAtual){
return cfg.atalhos.filter(a=>(a.pagina||paginas()[0].id)===pg)}
function trocarPagina(id){paginaAtual=id;
localStorage.setItem('omn9-pagina',id);fecharMenu();desenhar();
if(!$('#editor').hidden)desenharEditor()}
/* Posicoes de exibicao da pagina atual (empacotadas se COLUNAS<6) */
let posExibicao=new Map();
function atualizarPosExibicao(){
garantirPaginaAtual();const lista=atalhosPagina();
posExibicao=new Map();
if(COLUNAS>=6){lista.forEach(a=>posExibicao.set(a.id,
{coluna:a.coluna||0,linha:a.linha||0}));return}
const ocupadas=new Set();
const ordenada=[...lista].sort((x,y)=>(x.linha||0)-(y.linha||0)||
(x.coluna||0)-(y.coluna||0));
for(const a of ordenada){const[w0,h]=dims(a),w=Math.min(w0,COLUNAS);
let colocado=false;
for(let lin=0;!colocado;lin++)for(let col=0;col<=COLUNAS-w;col++){
const cel=[];for(let x=col;x<col+w;x++)for(let y=lin;y<lin+h;y++)
cel.push(x+','+y);
if(cel.some(c=>ocupadas.has(c)))continue;
cel.forEach(c=>ocupadas.add(c));
posExibicao.set(a.id,{coluna:col,linha:lin});colocado=true;break}}}
const estiloPos=(a,forcar)=>{const p=forcar||posExibicao.get(a.id)||
{coluna:a.coluna||0,linha:a.linha||0};
const w=(forcar||posExibicao.has(a.id))?Math.min(dims(a)[0],COLUNAS):dims(a)[0];
return `grid-column:${p.coluna+1} / span ${w};`+
`grid-row:${p.linha+1} / span ${dims(a)[1]}`};
/* Regrava a grade logica (6 col) a partir da ordem de exibicao:
   usado ao reorganizar em tela estreita. */
function materializarOrdem(arranjo){
const lista=atalhosPagina().map(a=>({a,p:arranjo.get(a.id)||
posExibicao.get(a.id)||{coluna:a.coluna||0,linha:a.linha||0}}))
.sort((x,y)=>x.p.linha-y.p.linha||x.p.coluna-y.p.coluna);
const ocupadas=new Set();
for(const{a}of lista){const[w,h]=dims(a);let ok=false;
for(let lin=0;!ok;lin++)for(let col=0;col<=6-w;col++){
const cel=[];for(let x=col;x<col+w;x++)for(let y=lin;y<lin+h;y++)
cel.push(x+','+y);
if(cel.some(c=>ocupadas.has(c)))continue;
cel.forEach(c=>ocupadas.add(c));a.coluna=col;a.linha=lin;ok=true;break}}}
function celulasDe(a,col=a.coluna||0,lin=a.linha||0,tam=a.tamanho||'1x1'){
const[w,h]=tam.split('x').map(Number),s=new Set();
for(let x=col;x<col+w;x++)for(let y=lin;y<lin+h;y++)s.add(x+','+y);return s}
function ocupantes(col,lin,tam,excetoId,pg=paginaAtual){
const alvo=celulasDe({},col,lin,tam);
return atalhosPagina(pg).filter(a=>a.id!==excetoId&&
[...celulasDe(a)].some(c=>alvo.has(c)))}
function primeiraLivre(tam='1x1',excetoId=null,pg=paginaAtual){
const[w,h]=tam.split('x').map(Number);
for(let lin=0;;lin++)for(let col=0;col<=6-w;col++)
if(!ocupantes(col,lin,tam,excetoId,pg).length)return{coluna:col,linha:lin}}
/* Ocupacao na exibicao (reorganizar/redimensionar em qualquer tela) */
function ocupantesExibicao(col,lin,tam,excetoId){
const alvo=celulasDe({},col,lin,tam);
return atalhosPagina().filter(a=>a.id!==excetoId&&
[...celulasDe(a,(posExibicao.get(a.id)||a).coluna||0,
(posExibicao.get(a.id)||a).linha||0)].some(c=>alvo.has(c)))}
/* Reflow ao arrastar (como tela inicial de celular): o arrastado ocupa a
   celula alvo e quem estava no caminho desliza para a celula livre mais
   proxima da posicao original (desempate em ordem de leitura). Funcao
   pura: recebe a lista e devolve Map id -> {coluna,linha} de TODOS,
   sem mexer em cfg nem no DOM. Como a grade cresce para baixo, sempre
   ha espaco; devolve null so se o alvo for invalido. */
function calcularReflow(atalhos,idArrastado,col,lin){
const arrastado=atalhos.find(a=>a.id===idArrastado);if(!arrastado)return null;
const[wA]=dims(arrastado);
if(col<0||lin<0||col>COLUNAS-wA)return null;
const pos=new Map(atalhos.map(a=>[a.id,
{coluna:a.coluna||0,linha:a.linha||0}]));
pos.set(idArrastado,{coluna:col,linha:lin});
const celulas=(a,p)=>{const[w,h]=dims(a),s=[];
for(let x=p.coluna;x<p.coluna+w;x++)
for(let y=p.linha;y<p.linha+h;y++)s.push(x+','+y);return s};
const alvo=new Set(celulas(arrastado,{coluna:col,linha:lin}));
const deslocados=atalhos.filter(a=>a.id!==idArrastado&&
celulas(a,pos.get(a.id)).some(c=>alvo.has(c)))
.sort((p,q)=>(p.linha||0)-(q.linha||0)||(p.coluna||0)-(q.coluna||0));
if(!deslocados.length)return pos;
const idsDeslocados=new Set(deslocados.map(a=>a.id));
const ocupadas=new Set(alvo);
for(const a of atalhos){
if(a.id===idArrastado||idsDeslocados.has(a.id))continue;
celulas(a,pos.get(a.id)).forEach(c=>ocupadas.add(c))}
const fim=atalhos.reduce((m,a)=>
Math.max(m,(a.linha||0)+dims(a)[1]),0)+deslocados.length+2;
for(const a of deslocados){
const[w]=dims(a),origem={coluna:a.coluna||0,linha:a.linha||0};
const candidatos=[];
for(let y=0;y<=fim;y++)for(let x=0;x<=COLUNAS-w;x++){
const p={coluna:x,linha:y};
if(celulas(a,p).some(c=>ocupadas.has(c)))continue;
candidatos.push({p,d:Math.abs(x-origem.coluna)+Math.abs(y-origem.linha)})}
candidatos.sort((p,q)=>p.d-q.d||p.p.linha-q.p.linha||
p.p.coluna-q.p.coluna);
const escolhido=candidatos[0].p;
pos.set(a.id,escolhido);
celulas(a,escolhido).forEach(c=>ocupadas.add(c))}
return pos}
function desenharAbas(){
const caixa=$('#abas-painel');if(!caixa)return;garantirPaginaAtual();
caixa.style.display=paginas().length>1?'':'none';
caixa.innerHTML=paginas().map(pg=>
`<button class="aba${pg.id===paginaAtual?' sel':''}" role="tab"
aria-label="Página ${esc(pg.nome)}" aria-selected="${pg.id===paginaAtual}"
onclick="trocarPagina('${esc(pg.id)}')">${esc(pg.nome)}</button>`).join('')}
function desenhar(){atualizarPosExibicao();desenharAbas();
const ferr=$('#ferramentas-painel');
if(ferr)ferr.hidden=!$('#grid')||!$('#editor').hidden||!!cfg.primeiroUso;
if(!$('#grid'))return;$('#grid').innerHTML=atalhosPagina().map(a=>
`<button class="card glass${classeTam(a)}" style="${estiloPos(a)};--c:${corSegura(a.cor)}" data-id="${esc(a.id)}" aria-label="Executar ${esc(a.nome)} no PC" onclick="executar('${esc(a.id)}')"><div class="ic" aria-hidden="true">${iconeHTML(a)}</div><div class="nm">${esc(a.nome)}</div></button>`).join('')
||'<p class="sub">Nenhum atalho nesta página ainda. Toque em Editar.</p>'}
/* Busca rapida pelo nome (sem acento), em todas as paginas */
const semAcentoBusca=t=>String(t||'').normalize('NFD')
.replace(/[\u0300-\u036f]/g,'').toLowerCase();
function buscarAtalhos(texto){
const caixa=$('#busca-resultados');const q=semAcentoBusca(texto).trim();
if(!q){caixa.hidden=true;caixa.innerHTML='';return}
const achados=cfg.atalhos.filter(a=>semAcentoBusca(a.nome).includes(q))
.slice(0,12);
caixa.innerHTML=achados.length?achados.map(a=>{
const pg=paginas().find(p=>p.id===(a.pagina||paginas()[0].id));
return `<button aria-label="Ir para o atalho ${esc(a.nome)}" onclick="irParaAtalho('${esc(a.id)}')">${iconeHTML(a)}
<span>${esc(a.nome)}</span><small>${esc(pg?pg.nome:'')}</small></button>`}).join('')
:'<button disabled>Nenhum atalho com esse nome</button>';
caixa.hidden=false}
function irParaAtalho(id){const a=cfg.atalhos.find(x=>x.id===id);if(!a)return;
$('#busca').value='';$('#busca-resultados').hidden=true;
if(!$('#editor').hidden)fecharEditor();
trocarPagina(a.pagina||paginas()[0].id);
setTimeout(()=>{const card=document.querySelector(
`#grid .card[data-id="${CSS.escape(id)}"]`);
if(card){card.scrollIntoView({behavior:'smooth',block:'center'});
card.classList.add('destaque');
setTimeout(()=>card.classList.remove('destaque'),2200)}},60)}
/* Deslize lateral no painel troca de pagina */
let toqueInicio=null;
document.addEventListener('touchstart',e=>{
if(!$('#editor').hidden||reorganizando)return;
const t=e.changedTouches[0];toqueInicio={x:t.clientX,y:t.clientY}},{passive:true});
document.addEventListener('touchend',e=>{
if(!toqueInicio||!$('#editor').hidden)return;
const t=e.changedTouches[0],dx=t.clientX-toqueInicio.x,
dy=t.clientY-toqueInicio.y;toqueInicio=null;
if(Math.abs(dx)<80||Math.abs(dy)>Math.abs(dx)*0.6)return;
const lista=paginas(),i=lista.findIndex(p=>p.id===paginaAtual);
const j=dx<0?i+1:i-1;
if(j>=0&&j<lista.length)trocarPagina(lista[j].id)},{passive:true});
async function executar(id){if(Date.now()<suprimirCliqueAte)return;
const a=cfg.atalhos.find(x=>x.id===id);
const f=a&&a.tipo==='funcao'?FUNCAO_POR_CHAVE[a.alvo]:null;
if(f&&f[4]){const ok=await modalConfirmar(f[1],
`Tem certeza? "${a.nome}" vai ${f[1].toLowerCase()} o PC agora.`,f[1],true);
if(!ok)return}
/* feedback visual imediato, antes da resposta do PC */
const card=document.querySelector(`#grid .card[data-id="${CSS.escape(id)}"]`);
const inicio=Date.now();if(card)card.classList.add('executando');
try{if(window.Omn9Android&&Omn9Android.vibrar)Omn9Android.vibrar(18);
else if(navigator.vibrate)navigator.vibrate(12)}catch(_){}
try{const r=await fetch('/api/action/'+encodeURIComponent(id),{method:'POST',headers:cabecalhos()});
const d=await r.json().catch(()=>({}));
if(r.status===401){toast('Este aparelho precisa parear de novo');mostrarPareamento()}
else toast(r.ok?'Executado no PC':(d.erro||'Erro ao executar'))}
catch(e){marcarConexao('sem');
toast('Sem conexão com o PC — o toque não foi executado')}
finally{const falta=Math.max(0,380-(Date.now()-inicio));
setTimeout(()=>{if(card)card.classList.remove('executando')},falta)}}
function token(){return localStorage.getItem('omn9-token')||''}
function credencial(){try{if(window.Omn9Android&&Omn9Android.lerCredencial){
const c=Omn9Android.lerCredencial();if(c)return c}}catch(_){}
return localStorage.getItem('omn9-aparelho')||''}
function guardarCredencial(c){localStorage.setItem('omn9-aparelho',c);
try{if(window.Omn9Android&&Omn9Android.guardarCredencial)
Omn9Android.guardarCredencial(c)}catch(_){}}
function cabecalhos(extra={}){const h={...extra};
if(token())h['X-Omn9-Token']=token();
if(credencial())h['X-Omn9-Aparelho']=credencial();return h}
const sufixoAuth=()=>{const q=[];
if(credencial())q.push('c='+encodeURIComponent(credencial()));
if(token())q.push('t='+encodeURIComponent(token()));
return q.length?'?'+q.join('&'):''}
/* ---- modal próprio (nada de pop-up do navegador) ---- */
let modalResolve=null;
function abrirModal(html){$('#modal-caixa').innerHTML=html;$('#modal').classList.add('aberto');
const campo=$('#modal-caixa input');if(campo)setTimeout(()=>campo.focus(),60)}
function fecharModal(valor){$('#modal').classList.remove('aberto');
if(modalResolve){const r=modalResolve;modalResolve=null;r(valor)}}
$('#modal').addEventListener('click',e=>{if(e.target.id==='modal')fecharModal(null)});
/* Teclado no modal: Esc fecha, Tab fica preso dentro da janela. */
document.addEventListener('keydown',e=>{
if(!$('#modal').classList.contains('aberto'))return;
if(e.key==='Escape'){e.preventDefault();fecharModal(null);return}
if(e.key!=='Tab')return;
const focaveis=[...$('#modal-caixa').querySelectorAll(
'button,input,select,textarea,a[href],[tabindex]')]
.filter(el=>!el.disabled&&el.offsetParent!==null);
if(!focaveis.length)return;
const primeiro=focaveis[0],ultimo=focaveis[focaveis.length-1];
if(e.shiftKey&&document.activeElement===primeiro){
e.preventDefault();ultimo.focus()}
else if(!e.shiftKey&&document.activeElement===ultimo){
e.preventDefault();primeiro.focus()}});
function modalConfirmar(titulo,texto,botao,perigo){return new Promise(res=>{modalResolve=res;
abrirModal(`<h3>${esc(titulo)}</h3><p>${esc(texto)}</p>
<div class="modal-botoes"><button onclick="fecharModal(false)">Cancelar</button>
<button class="${perigo?'perigo':'prim'}" onclick="fecharModal(true)">${esc(botao)}</button></div>`)})}
function modalToken(){return new Promise(res=>{modalResolve=res;
abrirModal(`<h3>Autorização necessária</h3><p>Este aparelho ainda não está autorizado
a editar. Escaneie o <b>QR code</b> no PC (Editar → Aparelhos)
ou pareie com o código de 6 dígitos. Sem autorização, nada é alterado.</p>
<details class="avancado"><summary>Opção avançada (token)</summary>
<label>Token administrativo</label><input id="m-token" autocomplete="off" placeholder="Cole ou digite o token"></details>
<div class="modal-botoes"><button onclick="fecharModal(null)">Cancelar</button>
<button class="prim" onclick="fecharModal(document.querySelector('#m-token').value.trim()||null)">Confirmar</button></div>`);
$('#m-token').addEventListener('keydown',e=>{if(e.key==='Enter')fecharModal(e.target.value.trim()||null)})})}
let desfazendo=false;
async function salvar(backup,redesenhar=true,silencioso=false){
let r;
try{r=await fetch('/api/config',{method:'POST',
headers:cabecalhos({'Content-Type':'application/json'}),body:JSON.stringify(cfg)})}
catch(e){marcarConexao('sem');
if(backup){cfg=backup;desenhar();if(redesenhar&&!$('#editor').hidden)desenharEditor()}
toast('Sem conexão com o PC — nada foi alterado');return false}
if(r.status===401){const t=await modalToken();
if(t){localStorage.setItem('omn9-token',t);return salvar(backup,redesenhar,silencioso)}
if(backup){cfg=backup;desenhar();if(redesenhar&&!$('#editor').hidden)desenharEditor()}
toast('Sem autorização, nada foi alterado');return false}
const d=await r.json().catch(()=>({}));
if(!r.ok){if(backup){cfg=backup;desenhar();if(redesenhar&&!$('#editor').hidden)desenharEditor()}
toast(d.erro||'Erro ao salvar');return false}
if(!silencioso)toast('Salvo');desenhar();return true}
/* Desfazer persistente: o historico mora no PC (arquivo), entao
   sobrevive a fechar o navegador e o Omn9. */
async function desfazer(){
try{const r=await fetch('/api/desfazer',{method:'POST',
headers:cabecalhos()});
const d=await r.json().catch(()=>({}));
if(!r.ok){toast(d.erro||'Nada para desfazer');return}
cfg=d.config;desenhar();
if(!$('#editor').hidden)desenharEditor();toast('Desfeito')}
catch(e){marcarConexao('sem');
toast('Sem conexão com o PC — nada foi desfeito')}}
/* Teclado na grade: setas movem o foco, Enter/Espaco no editor abre
   o menu do atalho. Cards do painel ja sao botoes (Enter executa). */
document.addEventListener('keydown',e=>{
const card=e.target.closest&&e.target.closest('.card,.edit-card');
if(card&&(e.key==='Enter'||e.key===' ')&&
card.classList.contains('edit-card')){
e.preventDefault();const r=card.getBoundingClientRect();
abrirMenu(card.dataset.id,r.left+16,r.top+16);return}
if(card&&e.key.startsWith('Arrow')){
e.preventDefault();
const grade=card.closest('.grid');
const cards=[...grade.querySelectorAll('.card,.edit-card')];
const i=cards.indexOf(card);
const passo=e.key==='ArrowRight'?1:e.key==='ArrowLeft'?-1:
e.key==='ArrowDown'?COLUNAS:-COLUNAS;
const alvo=cards[Math.max(0,Math.min(cards.length-1,i+passo))];
if(alvo)alvo.focus()}});
document.addEventListener('keydown',e=>{
if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='z'
&&!e.target.closest('input,textarea,select')){e.preventDefault();desfazer()}})
function copiaCfg(){return JSON.parse(JSON.stringify(cfg))}
function abrirEditor(reorganizar=false){const e=$('#editor'),p=$('#painel');
e.hidden=false;p.hidden=true;reorganizando=reorganizar;
const f=$('#ferramentas-painel');if(f)f.hidden=true;
document.body.classList.add('modo-edicao');
$('#btnEdit').innerHTML='← Voltar';
$('#btnEdit').setAttribute('aria-label','Voltar ao painel');
e.classList.remove('entra-modo');void e.offsetWidth;e.classList.add('entra-modo');
desenharEditor()}
function fecharEditor(){const e=$('#editor'),p=$('#painel');
e.hidden=true;p.hidden=false;reorganizando=false;fecharMenu();
document.body.classList.remove('modo-edicao');
$('#btnEdit').innerHTML='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z"/></svg>Editar';
$('#btnEdit').setAttribute('aria-label','Editar atalhos');
p.classList.remove('entra-modo');void p.offsetWidth;p.classList.add('entra-modo');
if(cfg.primeiroUso&&estadoServidor.local)mostrarBoasVindasPC();
else if(cfg.primeiroUso)mostrarBoasVindas();
else{if(!$('#grid'))p.innerHTML='<div class="grid" id="grid"></div>';desenhar()}}
$('#btnEdit').onclick=()=>{$('#editor').hidden?abrirEditor():fecharEditor()};
const ROTULO_TAM={'1x1':'Normal','2x1':'Largo','1x2':'Alto','2x2':'Grande'};
function abasEditorHTML(){garantirPaginaAtual();
return `<div class="abas" style="margin:0 0 14px">`+paginas().map(pg=>
`<button class="aba${pg.id===paginaAtual?' sel':''}"
aria-label="Página ${esc(pg.nome)}" aria-pressed="${pg.id===paginaAtual}"
onclick="trocarPagina('${esc(pg.id)}')">${esc(pg.nome)}</button>`).join('')+
`</div>`}
function modalTexto(titulo,rotulo,valor,botao){return new Promise(res=>{
modalResolve=res;abrirModal(`<h3>${esc(titulo)}</h3>
<label>${esc(rotulo)}</label>
<input id="m-texto" maxlength="40" value="${esc(valor||'')}">
<div class="modal-botoes"><button onclick="fecharModal(null)">Cancelar</button>
<button class="prim" onclick="fecharModal(document.querySelector('#m-texto').value.trim()||null)">${esc(botao)}</button></div>`);
$('#m-texto').addEventListener('keydown',e=>{
if(e.key==='Enter')fecharModal(e.target.value.trim()||null)})})}
async function novaPagina(){
if(paginas().length>=12){toast('Máximo de 12 páginas');return}
const nome=await modalTexto('Nova página','Nome da página','','Criar página');
if(!nome)return;const backup=copiaCfg();
const id='pg'+Date.now().toString(36);
cfg.paginas.push({id,nome});paginaAtual=id;
localStorage.setItem('omn9-pagina',id);
desenhar();atualizarEditor();await salvar(backup)}
async function renomearPagina(){
const pg=paginas().find(p=>p.id===paginaAtual);if(!pg)return;
const nome=await modalTexto('Renomear página','Nome da página',pg.nome,'Salvar');
if(!nome||nome===pg.nome)return;const backup=copiaCfg();pg.nome=nome;
desenhar();atualizarEditor();await salvar(backup)}
async function apagarPagina(){
if(paginas().length<=1){toast('A última página não pode ser apagada');return}
const pg=paginas().find(p=>p.id===paginaAtual);if(!pg)return;
const n=atalhosPagina().length;
if(!await modalConfirmar('Apagar página',
`Apagar a página "${pg.nome}"${n?` e seus ${n} atalhos`:''}? Dá para desfazer depois.`,'Apagar página',true))return;
const backup=copiaCfg();
cfg.atalhos=cfg.atalhos.filter(a=>(a.pagina||paginas()[0].id)!==pg.id);
cfg.paginas=paginas().filter(p=>p.id!==pg.id);
paginaAtual=cfg.paginas[0].id;localStorage.setItem('omn9-pagina',paginaAtual);
desenhar();atualizarEditor();await salvar(backup)}
async function moverPagina(dir){
const lista=paginas(),i=lista.findIndex(p=>p.id===paginaAtual),j=i+dir;
if(j<0||j>=lista.length)return;const backup=copiaCfg();
[lista[i],lista[j]]=[lista[j],lista[i]];
desenhar();atualizarEditor();await salvar(backup,true,true)}
async function menuMoverPagina(destino){const i=indiceMenu();fecharMenu();
if(i<0)return;const a=cfg.atalhos[i];const backup=copiaCfg();
a.pagina=destino;const livre=primeiraLivre(a.tamanho||'1x1',a.id,destino);
a.coluna=livre.coluna;a.linha=livre.linha;
desenhar();if(!$('#editor').hidden)desenharEditor();
if(await salvar(backup))toast('Atalho movido para '+
(paginas().find(p=>p.id===destino)||{}).nome)}
/* Edicao como lugar unico: Novo/Reorganizar + grade + secoes agrupadas
   (Organizar / Aplicativo). Configuracoes so com configuracao. */
let secaoAtual=null;
function linhaSecao(icone,titulo,desc,acao){
return `<button class="secao-linha glass" onclick="${acao}">
<span class="ic">${ICONES[icone]||ICONES.grid}</span>
<span class="grow"><b>${titulo}</b><small>${desc}</small></span>
<span class="seta">›</span></button>`}
function desenharEditor(){fluxo=null;secaoAtual=null;const e=$('#editor');
e.classList.remove('em-form');
atualizarPosExibicao();
const mt=$('#modo-nome');if(mt)mt.textContent=
reorganizando?'Reorganizar':'Editar';
const grade=`<div class="grade-wrap" id="grade-wrap">`+
(reorganizando?`<div class="grade-linhas" id="grade-linhas"></div>
<div class="alvo-celula" id="alvo-celula"></div>`:'')+
`<div class="grid${reorganizando?' reorganizando':''}" id="grade-editor">`+
atalhosPagina().map(a=>`<div class="edit-card glass${classeTam(a)}" style="${estiloPos(a)};--c:${corSegura(a.cor)}" data-id="${esc(a.id)}" tabindex="0" role="button" aria-label="Atalho ${esc(a.nome)}. Enter abre o menu de editar, tamanho e apagar">
<div class="ic" aria-hidden="true">${iconeHTML(a)}</div><div class="nm">${esc(a.nome)}</div>`+
(reorganizando?`<span class="borda borda-dir" data-borda="dir"></span>
<span class="borda borda-baixo" data-borda="baixo"></span>
<span class="borda borda-canto" data-borda="canto"></span>`:'')+
`</div>`).join('')+`</div></div>`;
e.innerHTML=`<div id="editor-home">`+(reorganizando
?`<div class="acoes-primarias">
<button class="prim" onclick="alternarReorganizar(false)">Concluir</button></div>
<p class="dica-curta" style="margin:0 0 14px">Arraste para mover · puxe a borda para mudar o tamanho</p>`
:`<div class="acoes-primarias">
<button class="prim" onclick="novo()">+ Novo atalho</button>
<button onclick="alternarReorganizar(true)">Reorganizar</button></div>
<div class="busca-wrap"><input id="busca" type="search" autocomplete="off"
aria-label="Buscar atalho pelo nome"
placeholder="Buscar atalho pelo nome…" oninput="buscarAtalhos(this.value)">
<div id="busca-resultados" hidden></div></div>`+
abasEditorHTML())+grade+(reorganizando?''
:`<p class="dica-curta">Segure um atalho para editar ou apagar.</p>
<h3 class="grupo-titulo">Organizar</h3>
<div class="menu-secoes">`+
linhaSecao('layers','Páginas','Criar, renomear e ordenar as abas','secaoPaginas()')+
linhaSecao('star','Começar rápido','Grades prontas e grade ideal','secaoComecar()')+
linhaSecao('wifi','Aparelhos','Pareamento e permissões','passoAparelhos()')+
linhaSecao('download','Backup','Desfazer, exportar e importar','secaoBackup()')+
`</div>
<h3 class="grupo-titulo">Aplicativo</h3>
<div class="menu-secoes">`+
linhaSecao('gear','Configurações','Tema, atualizações e ajuda','secaoConfiguracoes()')+
`</div>`)+
`</div><div id="form"></div>`;
if(reorganizando)desenharLinhas()
if(reorganizando)ligarReorganizar()}
/* ---- secoes do editor (uma tela por vez) ---- */
function secaoConfiguracoes(){secaoAtual='configuracoes';
const tema=document.documentElement.dataset.tema==='claro'?'Maré baixa':'Maré da noite';
const atu=estadoServidor.atualizacao||{};
const auto=atu.automatica!==false;
mostrar(`${cabecalho('Configurações','desenharEditor()')}
<h3 class="grupo-titulo" style="margin-top:6px">Aparência</h3>
<div class="menu-secoes">
<button class="secao-linha glass" onclick="alternarTema();secaoConfiguracoes()">
<span class="ic">${ICONES.sun}</span>
<span class="grow"><b>Tema</b><small>Maré baixa (areia) ou maré da noite, neste aparelho</small></span>
<span class="estado">${tema}</span></button></div>
<h3 class="grupo-titulo">Atualizações</h3>
<div class="menu-secoes">
<button class="secao-linha glass" onclick="alternarAtualizacaoAutomatica(${auto?'false':'true'})">
<span class="ic">${ICONES.update||ICONES.refresh}</span>
<span class="grow"><b>Buscar automaticamente</b><small>Avisa quando sair versão nova; aplica por cima, com seu toque</small></span>
<span class="estado">${auto?'Ligado':'Desligado'}</span></button>
<button class="secao-linha glass" onclick="verificarAtualizacaoManual(this)">
<span class="ic">${ICONES.refresh}</span>
<span class="grow"><b>Verificar agora</b><small>Versão atual: ${esc(atu.versaoAtual||'')}</small></span>
<span class="seta">›</span></button></div>
<h3 class="grupo-titulo">Sobre</h3>
<div class="menu-secoes">`+
linhaSecao('smile','Ajuda','Tour rápido dos gestos','mostrarAjuda()')+
`</div>
<p class="dica-curta">Omn9 ${esc(atu.versaoAtual||'')} · Iniciar com o Windows fica no ícone da bandeja, no PC.</p>`)}
async function alternarAtualizacaoAutomatica(ligar){
try{const r=await fetch('/api/atualizacao/preferencia',{method:'POST',
headers:{'Content-Type':'application/json',...cabecalhos()},
body:JSON.stringify({automatica:ligar})});
const d=await r.json().catch(()=>({}));
if(!r.ok)throw new Error(d.erro||r.status);
if(estadoServidor.atualizacao)estadoServidor.atualizacao.automatica=ligar;
toast(ligar?'Atualizações automáticas ligadas':'Atualizações automáticas desligadas');
secaoConfiguracoes()}
catch(e){toast('Não consegui salvar agora')}}
async function verificarAtualizacaoManual(btn){
btn.disabled=true;
try{const r=await fetch('/api/atualizacao/verificar',{method:'POST',
headers:{'Content-Type':'application/json',...cabecalhos()},body:'{}'});
const d=await r.json().catch(()=>({}));
if(d&&d.versaoAtual)estadoServidor.atualizacao=d;
verificarVersaoNova();
toast(d&&d.disponivel?'Nova versão disponível':
'Você já está na versão mais nova');
secaoConfiguracoes()}
catch(e){toast('Sem conexão para verificar agora');btn.disabled=false}}
function secaoPaginas(){secaoAtual='paginas';garantirPaginaAtual();
mostrar(`${cabecalho('Páginas','desenharEditor()')}`+
paginas().map(pg=>`<div class="linha-pagina glass${pg.id===paginaAtual?' atual':''}">
<span class="grow">${esc(pg.nome)}${pg.id===paginaAtual?' · atual':''}</span>`+
(pg.id===paginaAtual
?`<button onclick="renomearPagina()">Renomear</button>
<button onclick="moverPagina(-1)" aria-label="Mover página para a esquerda" title="Mover para a esquerda">◀</button>
<button onclick="moverPagina(1)" aria-label="Mover página para a direita" title="Mover para a direita">▶</button>
<button class="perigo" onclick="apagarPagina()">Apagar</button>`
:`<button onclick="trocarPagina('${esc(pg.id)}');secaoPaginas()">Abrir</button>`)+
`</div>`).join('')+
`<div class="bar" style="margin-top:16px">
<button class="prim" onclick="novaPagina()">+ Nova página</button></div>`)}
function secaoComecar(){secaoAtual='comecar';
mostrar(`${cabecalho('Começar rápido','desenharEditor()')}
<div class="menu-secoes">`+
linhaSecao('grid','Predefinições','Grade pronta pelo seu perfil','passoPredefinicoes()')+
linhaSecao('star','Grade ideal ✨','4 perguntas, grade montada para você','passoQuestionario()')+
`</div>`)}
function secaoBackup(){secaoAtual='backup';
mostrar(`${cabecalho('Backup','desenharEditor()')}
<div class="menu-secoes">`+
linhaSecao('refresh','Desfazer','Volta a última alteração (Ctrl+Z)','desfazer()')+
linhaSecao('download','Exportar','Grade + ícones em um arquivo','exportarGrade()')+
linhaSecao('update','Importar','Restaura grade e ícones de um arquivo',
"document.querySelector('#f-importar').click()")+
`</div><input id="f-importar" type="file" accept="application/json,.json" hidden
onchange="importarGrade(this)">`)}
function atualizarEditor(){if(secaoAtual==='paginas')secaoPaginas();
else desenharEditor()}
function alternarReorganizar(v){reorganizando=v;fecharMenu();desenharEditor()}
/* ---- menu de contexto proprio: botao direito / segurar pressionado ---- */
let menuId=null;
function fecharMenu(){$('#menu').classList.remove('aberto');menuId=null}
function abrirMenu(id,x,y){const a=cfg.atalhos.find(v=>v.id===id);if(!a)return;
menuId=id;const m=$('#menu');
m.innerHTML=`<div class="menu-titulo">${esc(a.nome)}</div>
<button role="menuitem" onclick="menuEditar()">Editar</button>
<div class="menu-rotulo">Tamanho</div><div class="menu-tams">`+
Object.entries(ROTULO_TAM).map(([v,r])=>
`<button class="${(a.tamanho||'1x1')===v?'sel':''}" onclick="menuTamanho('${v}')">${r}</button>`).join('')+
`</div>`+(paginas().length>1?`<div class="menu-rotulo">Mover para página</div>`+
paginas().filter(pg=>pg.id!==(a.pagina||paginas()[0].id)).map(pg=>
`<button onclick="menuMoverPagina('${esc(pg.id)}')">${esc(pg.nome)}</button>`).join(''):'')+
`<button role="menuitem" onclick="menuReorganizar()">Reorganizar grade</button>
<div class="menu-sep"></div>
<button role="menuitem" class="menu-perigo" onclick="menuApagar()">Apagar</button>`;
m.classList.add('aberto');
const r=m.getBoundingClientRect();
m.style.left=Math.max(8,Math.min(x,innerWidth-r.width-8))+'px';
m.style.top=Math.max(8,Math.min(y,innerHeight-r.height-8))+'px'}
function indiceMenu(){return cfg.atalhos.findIndex(a=>a.id===menuId)}
function menuEditar(){const i=indiceMenu();fecharMenu();if(i<0)return;
if($('#editor').hidden)abrirEditor();else{reorganizando=false;desenharEditor()}
editar(i)}
async function menuTamanho(v){const i=indiceMenu();fecharMenu();if(i<0)return;
const a=cfg.atalhos[i];
if((a.tamanho||'1x1')===v)return;
const backup=copiaCfg();a.tamanho=v;
const[w]=dims(a);
if((a.coluna||0)>6-w||ocupantes(a.coluna||0,a.linha||0,v,a.id,a.pagina).length){
const livre=primeiraLivre(v,a.id,a.pagina);a.coluna=livre.coluna;a.linha=livre.linha}
const grade=$('#grade-editor');
const antes=grade&&!$('#editor').hidden?retratos(grade):null;
desenhar();if(!$('#editor').hidden)desenharEditor();
if(antes&&$('#grade-editor'))flipGrade($('#grade-editor'),antes);
await salvar(backup)}
function menuReorganizar(){fecharMenu();abrirEditor(true)}
async function menuApagar(){const i=indiceMenu();fecharMenu();if(i>=0)apagar(i)}
document.addEventListener('click',e=>{
if(Date.now()<suprimirCliqueAte)return; /* soltar apos segurar nao fecha o menu */
if(!e.target.closest('#menu'))fecharMenu()});
document.addEventListener('keydown',e=>{
if(e.key==='Escape'){fecharMenu();fecharModal(null)}});
addEventListener('resize',fecharMenu);
addEventListener('scroll',fecharMenu,true);
/* Botao direito: menu do Omn9 no atalho; em qualquer outro lugar, nada */
document.addEventListener('contextmenu',e=>{
const cartao=e.target.closest?e.target.closest('#grid .card,#grade-editor .edit-card'):null;
if(e.target.closest('input,textarea,select'))return;
e.preventDefault();
if(cartao)abrirMenu(cartao.dataset.id,e.clientX,e.clientY)});
/* Segurar pressionado (dedo ou mouse): mesmo menu, sem selecionar texto */
document.addEventListener('pointerdown',e=>{
const cartao=e.target.closest?e.target.closest('#grid .card,#grade-editor .edit-card'):null;
if(!cartao||e.button===2||reorganizando)return;
const x0=e.clientX,y0=e.clientY,id=cartao.dataset.id;
const timer=setTimeout(()=>{suprimirCliqueAte=Date.now()+700;
if(navigator.vibrate)navigator.vibrate(15);abrirMenu(id,x0,y0)},520);
const limpar=ev=>{if(ev.type==='pointermove'&&
Math.hypot(ev.clientX-x0,ev.clientY-y0)<12)return;
clearTimeout(timer);
document.removeEventListener('pointermove',limpar);
document.removeEventListener('pointerup',limpar);
document.removeEventListener('pointercancel',limpar)};
document.addEventListener('pointermove',limpar);
document.addEventListener('pointerup',limpar);
document.addEventListener('pointercancel',limpar)});
/* FLIP com moldagem: inverte posicao E escala e anima so transform,
   entao o cartao "se molda" a nova forma em vez de pular seco. */
const EASE_MOLDAR='cubic-bezier(.16,1,.3,1)';
function flipGrade(grade,antes,exceto=null){
for(const el of grade.children){if(el===exceto)continue;
const a=antes.get(el.dataset.id);if(!a)continue;
const b=el.getBoundingClientRect();
const mx=a.left-b.left,my=a.top-b.top;
const sx=b.width?a.width/b.width:1,sy=b.height?a.height/b.height:1;
if(!mx&&!my&&Math.abs(sx-1)<.01&&Math.abs(sy-1)<.01)continue;
el.classList.add('moldando');
el.style.transition='none';el.style.transformOrigin='top left';
el.style.transform=`translate(${mx}px,${my}px) scale(${sx},${sy})`;
requestAnimationFrame(()=>requestAnimationFrame(()=>{
el.style.transition=`transform .4s ${EASE_MOLDAR}`;
el.style.transform='';
el.addEventListener('transitionend',()=>{
el.style.transition='';el.style.transformOrigin='';
el.classList.remove('moldando')},{once:true})}))}}
function retratos(grade){return new Map(
[...grade.children].map(el=>[el.dataset.id,el.getBoundingClientRect()]))}
/* Linhas da grade: celulas vazias atras, linhas extras p/ soltar longe */
function linhasGrade(){
const fim=atalhosPagina().reduce((m,a)=>Math.max(m,
((posExibicao.get(a.id)||a).linha||0)+dims(a)[1]),0);
return Math.max(4,fim+2)}
function desenharLinhas(){const caixa=$('#grade-linhas');if(!caixa)return;
caixa.innerHTML='<i></i>'.repeat(COLUNAS*linhasGrade())}
function metricaGrade(grade){
const r=grade.getBoundingClientRect();
const gap=parseFloat(getComputedStyle(grade).gap)||16;
const celW=(r.width-gap*(COLUNAS-1))/COLUNAS;
const celH=parseFloat(getComputedStyle(grade).gridAutoRows)||158;
return{r,gap,celW,celH,passoX:celW+gap,passoY:celH+gap}}
function celulaDoPonteiro(grade,x,y,a){
const m=metricaGrade(grade),[w,h]=dims(a);
const col=Math.min(COLUNAS-w,Math.max(0,
Math.round((x-m.r.left-m.celW/2)/m.passoX)));
const lin=Math.min(60,Math.max(0,
Math.round((y-m.r.top-m.celH/2)/m.passoY)));
return{coluna:col,linha:lin,m}}
function mostrarAlvo(col,lin,tam,classe=''){
const alvo=$('#alvo-celula'),grade=$('#grade-editor');
if(!alvo||!grade)return;
const m=metricaGrade(grade),[w,h]=tam.split('x').map(Number);
const antes=alvo.getBoundingClientRect(),visivel=alvo.style.opacity==='1';
alvo.className='alvo-celula '+classe;
alvo.style.left=(col*m.passoX)+'px';alvo.style.top=(lin*m.passoY)+'px';
alvo.style.width=(w*m.celW+(w-1)*m.gap)+'px';
alvo.style.height=(h*m.celH+(h-1)*m.gap)+'px';
alvo.style.opacity=1;
if(visivel&&antes.width){const depois=alvo.getBoundingClientRect();
alvo.style.transition='none';
alvo.style.transform=`translate(${antes.left-depois.left}px,`+
`${antes.top-depois.top}px) scale(${antes.width/depois.width},`+
`${antes.height/depois.height})`;
requestAnimationFrame(()=>{alvo.style.transition='';
alvo.style.transform=''})}}
function esconderAlvo(){const alvo=$('#alvo-celula');
if(alvo)alvo.style.opacity=0}
/* ---- reorganizar: arrastar p/ mover + puxar a borda p/ redimensionar ---- */
function ligarReorganizar(){
const grade=$('#grade-editor');if(!grade)return;
grade.querySelectorAll('.edit-card').forEach(card=>{
card.addEventListener('pointerdown',ev=>{
if(ev.button!==undefined&&ev.button!==0)return;
fecharMenu();
const borda=ev.target.closest('.borda');
if(borda)iniciarResize(ev,card,borda.dataset.borda);
else iniciarArrasto(ev,card)})})}
function iniciarArrasto(ev,card){
const grade=$('#grade-editor'),backup=copiaCfg();
const a=cfg.atalhos.find(v=>v.id===card.dataset.id);if(!a)return;
const origem={...(posExibicao.get(a.id)||{coluna:a.coluna||0,linha:a.linha||0})};
const inicio={x:ev.clientX,y:ev.clientY};
const reduzido=matchMedia('(prefers-reduced-motion: reduce)').matches;
let fantasma=null,dx=0,dy=0,alvoAtual=null,ultimoAlvo='';
/* Fantasma com atraso elastico leve: segue o ponteiro por lerp em
   requestAnimationFrame (so transform, barato), escala ao pegar/soltar */
let raf=0,ultimoT=0,escala=1,escalaAlvo=1;
const fantasmaPos={x:0,y:0},fantasmaAlvo={x:0,y:0};
const desenharFantasma=()=>{if(fantasma)fantasma.style.transform=
`translate3d(${fantasmaPos.x}px,${fantasmaPos.y}px,0) scale(${escala})`};
const passoFantasma=t=>{
if(!fantasma){raf=0;return}
const dt=ultimoT?Math.min(50,t-ultimoT):16;ultimoT=t;
const k=reduzido?1:1-Math.exp(-dt/65);
fantasmaPos.x+=(fantasmaAlvo.x-fantasmaPos.x)*k;
fantasmaPos.y+=(fantasmaAlvo.y-fantasmaPos.y)*k;
escala+=(escalaAlvo-escala)*k;
desenharFantasma();
if(Math.abs(fantasmaAlvo.x-fantasmaPos.x)>.15||
Math.abs(fantasmaAlvo.y-fantasmaPos.y)>.15||
Math.abs(escalaAlvo-escala)>.002)
raf=requestAnimationFrame(passoFantasma);
else{fantasmaPos.x=fantasmaAlvo.x;fantasmaPos.y=fantasmaAlvo.y;
escala=escalaAlvo;desenharFantasma();raf=0;ultimoT=0}};
const acordarFantasma=()=>{
if(!raf&&fantasma){ultimoT=0;raf=requestAnimationFrame(passoFantasma)}};
const pararFantasma=()=>{if(raf)cancelAnimationFrame(raf);raf=0;ultimoT=0};
/* Previa viva do reflow: vizinhos deslizam (so transform) para abrir
   espaco; nenhum no da grade e movido/recriado durante o arrasto */
const aplicarPrevia=arranjo=>{
const m=metricaGrade(grade);
grade.querySelectorAll('.edit-card').forEach(el=>{
if(el===card)return;
const outro=cfg.atalhos.find(v=>v.id===el.dataset.id);
const p=arranjo&&arranjo.get(el.dataset.id);
if(!outro||!p){el.style.transform='';return}
const base=posExibicao.get(outro.id)||outro;
const mx=(p.coluna-(base.coluna||0))*m.passoX;
const my=(p.linha-(base.linha||0))*m.passoY;
el.style.transform=(mx||my)?`translate3d(${mx}px,${my}px,0)`:''})};
function limparListeners(){
card.removeEventListener('pointermove',moverEv);
card.removeEventListener('pointerup',soltarEv);
card.removeEventListener('pointercancel',cancelarEv)}
const limpar=()=>{
limparListeners();pararFantasma();
document.querySelectorAll('.arrastando-fantasma').forEach(f=>f.remove());
fantasma=null;card.classList.remove('arrastando-origem');
aplicarPrevia(null);esconderAlvo()};
const deslizarFantasma=async destino=>{
/* Duracao proporcional a distancia (com teto): longe desliza macio,
   perto nao fica lento */
const dist=Math.hypot(destino.x-fantasmaPos.x,destino.y-fantasmaPos.y);
const dur=reduzido?0:Math.round(Math.min(580,Math.max(320,300+dist*.35)));
pararFantasma();escalaAlvo=1;
fantasma.classList.add('soltando');
fantasma.style.transitionDuration=dur+'ms';
fantasmaPos.x=destino.x;fantasmaPos.y=destino.y;escala=1;
desenharFantasma();
await new Promise(r=>setTimeout(r,dur+20))};
const moverEv=e=>{
if(!fantasma){
if(Math.hypot(e.clientX-inicio.x,e.clientY-inicio.y)<7)return;
/* Um unico fantasma por arrasto, criado uma vez e reutilizado;
   nenhum no da grade e recriado ou movido durante o arrasto, entao
   passar por cima de outro atalho nao duplica nem trava. */
document.querySelectorAll('.arrastando-fantasma').forEach(f=>f.remove());
const r=card.getBoundingClientRect();dx=inicio.x-r.left;dy=inicio.y-r.top;
fantasma=card.cloneNode(true);
fantasma.removeAttribute('id');
fantasma.querySelectorAll('.borda,.tam-chip').forEach(b=>b.remove());
fantasma.classList.add('arrastando-fantasma');
fantasma.classList.remove('arrastando-origem');
fantasma.style.width=r.width+'px';fantasma.style.height=r.height+'px';
fantasmaPos.x=fantasmaAlvo.x=r.left;
fantasmaPos.y=fantasmaAlvo.y=r.top;
escala=1;escalaAlvo=1.05;
document.body.appendChild(fantasma);card.classList.add('arrastando-origem');
desenharFantasma();
try{card.setPointerCapture(e.pointerId)}catch(_){}}
e.preventDefault();
fantasmaAlvo.x=e.clientX-dx;fantasmaAlvo.y=e.clientY-dy;
acordarFantasma();
/* Previa de encaixe + reflow: destaque e vizinhos deslizando */
const centro={x:fantasmaAlvo.x+card.offsetWidth/2,
y:fantasmaAlvo.y+card.offsetHeight/2};
const cel=celulaDoPonteiro(grade,centro.x,centro.y,a);
const chave=cel.coluna+','+cel.linha;
if(chave===ultimoAlvo)return;ultimoAlvo=chave;
const virtuais=atalhosPagina().map(v=>({...v,
...(posExibicao.get(v.id)||{coluna:v.coluna||0,linha:v.linha||0})}));
const arranjo=calcularReflow(virtuais,a.id,cel.coluna,cel.linha);
alvoAtual={...cel,arranjo};
aplicarPrevia(arranjo);
mostrarAlvo(cel.coluna,cel.linha,a.tamanho||'1x1','')};
const cancelarEv=async()=>{
if(!fantasma){limpar();return}
suprimirCliqueAte=Date.now()+450;
limparListeners();esconderAlvo();aplicarPrevia(null);
const r=card.getBoundingClientRect();
await deslizarFantasma({x:r.left,y:r.top});
limpar()};
const soltarEv=async e=>{
if(!fantasma){limpar();return}
const alvo=alvoAtual,origemRect=card.getBoundingClientRect();
const mudou=alvo&&alvo.arranjo&&atalhosPagina().some(v=>{
const p=alvo.arranjo.get(v.id),base=posExibicao.get(v.id)||v;
return p&&(p.coluna!==(base.coluna||0)||p.linha!==(base.linha||0))});
const m=metricaGrade(grade);
const destino=mudou
?{x:m.r.left+alvo.coluna*m.passoX,y:m.r.top+alvo.linha*m.passoY}
:{x:origemRect.left,y:origemRect.top};
limparListeners();esconderAlvo();
suprimirCliqueAte=Date.now()+450;
await deslizarFantasma(destino);
const antes=retratos(grade);
if(mudou){
/* Aplica o arranjo inteiro (arrastado + vizinhos que abriram espaco).
   Tela larga: posicao logica exata. Tela estreita: a nova ordem de
   exibicao e regravada empacotada na grade logica de 6 colunas. */
if(COLUNAS>=6){for(const v of atalhosPagina()){
const p=alvo.arranjo.get(v.id);if(!p)continue;
v.coluna=p.coluna;v.linha=p.linha}}
else materializarOrdem(alvo.arranjo);
atualizarPosExibicao();
for(const v of atalhosPagina()){
const el=grade.querySelector(`[data-id="${CSS.escape(v.id)}"]`);
if(el)el.style.cssText+=estiloPos(v)}}
aplicarPrevia(null);
document.querySelectorAll('.arrastando-fantasma').forEach(f=>f.remove());
fantasma=null;card.classList.remove('arrastando-origem');
if(!mudou)return;
desenharLinhas();
flipGrade(grade,antes,card);
await salvar(backup,true,true)};
card.addEventListener('pointermove',moverEv);
card.addEventListener('pointerup',soltarEv);
card.addEventListener('pointercancel',cancelarEv)}
function iniciarResize(ev,card,lado){
ev.preventDefault();ev.stopPropagation();
const grade=$('#grade-editor'),backup=copiaCfg();
const a=cfg.atalhos.find(v=>v.id===card.dataset.id);if(!a)return;
const tam0=a.tamanho||'1x1';
const [cols0,rows0]=tam0.split('x').map(Number);
const inicio={x:ev.clientX,y:ev.clientY};
let cols=cols0,rows=rows0,valido=true,mudou=false;
card.querySelectorAll('.tam-chip').forEach(c=>c.remove());
const chip=document.createElement('span');chip.className='tam-chip';
chip.textContent=cols0+' × '+rows0;card.appendChild(chip);
card.classList.add('redimensionando');
try{card.setPointerCapture(ev.pointerId)}catch(_){}
const limpar=()=>{
card.removeEventListener('pointermove',moverEv);
card.removeEventListener('pointerup',soltarEv);
card.removeEventListener('pointercancel',cancelarEv);
chip.remove();card.classList.remove('redimensionando');esconderAlvo()};
const baseResize=posExibicao.get(a.id)||{coluna:a.coluna||0,linha:a.linha||0};
const aplicar=(nc,nr)=>{
const antes=retratos(grade);
card.className='edit-card glass redimensionando'+
classeTam({tamanho:nc+'x'+nr});
card.style.cssText+=estiloPos({...a,tamanho:nc+'x'+nr},baseResize);
card.appendChild(chip);
flipGrade(grade,antes)};
const moverEv=e=>{
e.preventDefault();
const m=metricaGrade(grade);
let nc=cols,nr=rows;
if(lado!=='baixo')
nc=Math.min(2,COLUNAS-(baseResize.coluna||0),Math.max(1,
Math.round((cols0*m.passoX+(e.clientX-inicio.x))/m.passoX)));
if(lado!=='dir')
nr=Math.min(2,Math.max(1,
Math.round((rows0*m.passoY+(e.clientY-inicio.y))/m.passoY)));
if(nc===cols&&nr===rows)return;
cols=nc;rows=nr;mudou=true;
const tam=cols+'x'+rows;
valido=!ocupantesExibicao(baseResize.coluna||0,baseResize.linha||0,tam,a.id).length;
chip.textContent=cols+' × '+rows+(valido?'':' · ocupado');
mostrarAlvo(baseResize.coluna||0,baseResize.linha||0,tam,valido?'':'invalido');
if(valido)aplicar(cols,rows)};
const cancelarEv=()=>{limpar();suprimirCliqueAte=Date.now()+400;
if(mudou)desenharEditor()};
const soltarEv=async()=>{
const ok=mudou&&valido&&(cols!==cols0||rows!==rows0);
limpar();suprimirCliqueAte=Date.now()+400;
if(!ok){if(mudou)desenharEditor();return}
a.tamanho=cols+'x'+rows;desenharLinhas();
await salvar(backup,true,true)};
card.addEventListener('pointermove',moverEv);
card.addEventListener('pointerup',soltarEv);
card.addEventListener('pointercancel',cancelarEv)}
async function apagar(i){const nome=cfg.atalhos[i].nome;
if(!await modalConfirmar('Apagar atalho',`Apagar "${nome}" da sua grade?`,'Apagar',true))return;
const backup=copiaCfg();cfg.atalhos.splice(i,1);
desenhar();if(!$('#editor').hidden)desenharEditor();
await salvar(backup)}
/* ---- fluxo de criação em passos ---- */
function novo(){editando=-1;fluxo={dados:{nome:'',tipo:'programa',alvo:'',icone:'grid',cor:'#3f8f7d'}};passoTipo()}
function editar(i){editando=i;fluxo={dados:{...cfg.atalhos[i]}};
const t=fluxo.dados.tipo;
if(t==='site')passoSite();else if(t==='tecla')passoTecla();
else if(t==='funcao'||LEGADO_FUNCAO[t])passoFuncao();else passoPrograma(true)}
function cabecalho(titulo,voltar){return `<div class="passos"><button onclick="${voltar}">← Voltar</button>
<h3>${esc(titulo)}</h3></div>`}
function mostrar(html){$('#editor').classList.add('em-form');
$('#form').innerHTML=`<div class="ed glass" style="border-radius:24px;padding:20px;margin:16px 0">${html}</div>`;
$('#form').scrollIntoView({behavior:'smooth',block:'start'})}
function passoTipo(){const cats=[
['programa','Programa do PC','Já instalado no PC','grid','#3f8f7d'],
['site','Site','Endereço da internet','globe','#35705f'],
['tecla','Tecla','Copiar, colar, captura…','key','#d99a45'],
['funcao','Função pronta','Som, tela, energia…','star','#d99a45']];
mostrar(`${cabecalho(editando<0?'Novo atalho':'Editar atalho','desenharEditor()')}
<div class="tipos">`+
cats.map(c=>`<button class="tipo glass" style="--c:${c[4]}" onclick="escolherCategoria('${c[0]}')">
<div class="ic" style="color:${c[4]}">${ICONES[c[3]]}</div><b>${c[1]}</b><small>${c[2]}</small></button>`).join('')+`</div>`)}
function escolherCategoria(c){if(c==='programa')passoPrograma();
else if(c==='site')passoSite();else if(c==='tecla')passoTecla();else passoFuncao()}
async function buscarProgramas(){
let r=await fetch('/api/programas',{headers:cabecalhos()});
if(r.status===401){const t=await modalToken();if(!t)return null;
localStorage.setItem('omn9-token',t);
r=await fetch('/api/programas',{headers:cabecalhos()})}
if(!r.ok){toast('Não consegui ler os programas do PC');return null}
return await r.json()}
async function passoPrograma(avancadoAberto=false){
mostrar(`${cabecalho('Programa do PC','passoTipo()')}
<label>Buscar programa</label><input id="f-busca" placeholder="Ex.: Chrome, Word, Spotify" autocomplete="off">
<div class="chips" id="f-cats"></div>
<div class="progs" id="f-progs"><p class="sub">Procurando programas no PC…</p></div>
<details class="avancado" ${avancadoAberto?'open':''}><summary>Opções avançadas</summary>
<label>Nome</label><input id="f-nome-manual" value="${esc(fluxo.dados.nome||'')}">
<label>Comando ou caminho</label><input id="f-cmd-manual" value="${esc(fluxo.dados.alvo||'')}" placeholder="Ex.: code">
<p class="erro" id="f-erro-manual"></p>
<div class="bar"><button class="prim" onclick="programaManual()">Continuar</button></div></details>`);
$('#f-busca').addEventListener('input',e=>listarProgramas(e.target.value));
if(!programasCache)programasCache=await buscarProgramas();
listarProgramas('')}
const CATEGORIAS=[['todos','Todos'],['windows','Do Windows'],['instalados','Instalados'],
['store','Microsoft Store']];
const ROTULO_CAT={windows:'Do Windows',instalados:'Instalados',store:'Microsoft Store'};
const semAcento=s=>String(s).normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase();
function filtrarCategoria(cat){filtroCat=cat;listarProgramas($('#f-busca')?.value||'')}
function linhaPrograma(p){return `<button class="prog glass" onclick="escolherPrograma('${p.id}')">
<img loading="lazy" src="/api/programas/icone?id=${p.id}${sufixoAuth()?'&'+sufixoAuth().slice(1):''}" alt=""
onerror="iconeFalhou(this)">
<span><b>${esc(p.nome)}</b><small>${esc(ROTULO_CAT[p.categoria]||'Programa')}</small></span></button>`}
function listarProgramas(filtro){const caixa=$('#f-progs');if(!caixa)return;
if(!programasCache){caixa.innerHTML='<p class="sub">Sem autorização para listar. Use Opções avançadas.</p>';return}
const todos=programasCache.programas;
const cats=$('#f-cats');
if(cats)cats.innerHTML=CATEGORIAS.map(c=>{const n=c[0]==='todos'?todos.length
:todos.filter(p=>p.categoria===c[0]).length;
return `<button class="${filtroCat===c[0]?'sel':''}" onclick="filtrarCategoria('${c[0]}')">${c[1]} (${n})</button>`}).join('');
const f=semAcento(filtro.trim());
let lista=todos.filter(p=>(filtroCat==='todos'||p.categoria===filtroCat)
&&(!f||semAcento(p.nome).includes(f)));
const total=lista.length;lista=lista.slice(0,150);
let html=programasCache.aviso?`<p class="sub">${esc(programasCache.aviso)}</p>`:'';
if(!lista.length){html+='<p class="sub">Nada aqui. Tente outra busca.</p>'}
else if(filtroCat==='todos'&&!f){
for(const c of ['windows','instalados','store']){
const grupo=lista.filter(p=>p.categoria===c);
if(grupo.length)html+=`<div class="grupo">${ROTULO_CAT[c]}</div>`+grupo.map(linhaPrograma).join('')}}
else{let letra='';
for(const p of lista){const l=(semAcento(p.nome)[0]||'#').toUpperCase();
const cab=/[A-Z]/.test(l)?l:'#';
if(cab!==letra){letra=cab;html+=`<div class="letra">${cab}</div>`}
html+=linhaPrograma(p)}}
if(total>lista.length)html+=`<p class="sub">${lista.length} de ${total} — refine a busca.</p>`;
caixa.innerHTML=html}
function iconeFalhou(img){const s=document.createElement('span');s.className='gen';s.innerHTML=ICONES.grid;img.replaceWith(s)}
async function escolherPrograma(id){const p=programasCache.programas.find(x=>x.id===id);if(!p)return;
fluxo.dados={...fluxo.dados,nome:p.nome,tipo:'programa',alvo:p.comando,icone:'img:programas/v2/'+id+'.png'};
/* garante que o ícone real foi extraído e cacheado no PC antes de salvar */
try{await fetch('/api/programas/icone?id='+id,{headers:cabecalhos()})}catch(e){}
passoPrevia()}
function programaManual(){const nome=$('#f-nome-manual').value.trim(),cmd=$('#f-cmd-manual').value.trim();
if(!nome||!cmd){$('#f-erro-manual').textContent='Preencha o nome e o comando para continuar.';return}
fluxo.dados={...fluxo.dados,nome,tipo:'programa',alvo:cmd,
icone:(fluxo.dados.icone||'grid').startsWith('img:programas/')?'grid':(fluxo.dados.icone||'grid')};
passoPrevia()}
function passoSite(){const d=fluxo.dados;
mostrar(`${cabecalho('Site','passoTipo()')}
<label>Endereço (pode ser sem https://)</label><input id="f-url" placeholder="Ex.: youtube.com" autocomplete="off"
value="${esc(d.tipo==='site'?d.alvo:'')}">
<label>Nome (opcional)</label><input id="f-nome-site" value="${esc(d.tipo==='site'?d.nome:'')}" placeholder="Ex.: YouTube">
<p class="erro" id="f-erro-site"></p>
<div class="bar"><button class="prim" onclick="siteContinuar()">Continuar</button></div>`)}
function siteContinuar(){let url=$('#f-url').value.trim();const nome=$('#f-nome-site').value.trim();
if(!url){$('#f-erro-site').textContent='Digite o endereço do site.';return}
if(!/^https?:\/\//i.test(url))url='https://'+url;
let host='';try{host=new URL(url).hostname}catch(e){}
if(!host||!host.includes('.')){$('#f-erro-site').textContent='Esse endereço não parece um site. Confira e tente de novo.';return}
fluxo.dados={...fluxo.dados,nome:nome||host.replace(/^www\./,''),tipo:'site',alvo:url,icone:'globe'};
passoPrevia()}
function passoTecla(){const d=fluxo.dados;
mostrar(`${cabecalho('Tecla ou combinação','passoTipo()')}
<div class="chips">`+PRESETS_TECLA.map(p=>
`<button class="${d.tipo==='tecla'&&d.alvo===p[1]?'sel':''}" onclick="teclaPreset('${p[1]}','${p[0]}')">${p[0]}<br><small>${p[1]}</small></button>`).join('')+`</div>
<div class="bar"><button onclick="capturarTecla(this)">⌨ Capturar do teclado</button></div>
<p class="sub" id="f-tecla-atual">${d.tipo==='tecla'&&d.alvo?'Combinação atual: '+esc(d.alvo):''}</p>
<label>Nome do botão</label><input id="f-nome-tecla" value="${esc(d.tipo==='tecla'?d.nome:'')}" placeholder="Ex.: Copiar">
<p class="erro" id="f-erro-tecla"></p>
<div class="bar"><button class="prim" onclick="teclaContinuar()">Continuar</button></div>`)}
function teclaPreset(combo,nome){fluxo.dados={...fluxo.dados,tipo:'tecla',alvo:combo,icone:'key'};
if(!$('#f-nome-tecla').value.trim())$('#f-nome-tecla').value=nome;
$('#f-tecla-atual').textContent='Combinação atual: '+combo;
document.querySelectorAll('.chips button').forEach(b=>b.classList.toggle('sel',b.textContent.includes(combo)))}
function capturarTecla(botao){botao.textContent='Pressione a combinação agora… (Esc cancela)';
const ouvir=e=>{e.preventDefault();
if(e.key==='Escape'){document.removeEventListener('keydown',ouvir,true);botao.textContent='⌨ Capturar do teclado';return}
const partes=[];if(e.ctrlKey)partes.push('ctrl');if(e.altKey)partes.push('alt');
if(e.shiftKey)partes.push('shift');if(e.metaKey)partes.push('win');
const k=e.key.toLowerCase();
if(['control','alt','shift','meta'].includes(k))return;
partes.push(k===' '?'espaco':k);
document.removeEventListener('keydown',ouvir,true);
botao.textContent='⌨ Capturar do teclado';
teclaPreset(partes.join('+'),partes.join('+'))};
document.addEventListener('keydown',ouvir,true)}
function teclaContinuar(){const nome=$('#f-nome-tecla').value.trim();
if(fluxo.dados.tipo!=='tecla'||!fluxo.dados.alvo){
$('#f-erro-tecla').textContent='Escolha uma combinação pronta ou capture uma no teclado.';return}
fluxo.dados.nome=nome||fluxo.dados.alvo;passoPrevia()}
function passoFuncao(){const atual=fluxo.dados.tipo==='funcao'?fluxo.dados.alvo:fluxo.dados.tipo;
mostrar(`${cabecalho('Função pronta','passoTipo()')}
`+
FUNCOES.map(g=>`<div class="grupo">${esc(g[0])}</div><div class="tipos">`+
g[1].map(f=>`<button class="tipo glass" style="--c:${f[3]};${f[0]===atual?'border-color:#3f8f7d':''}"
onclick="escolherFuncao('${f[0]}')">
<div class="ic" style="color:${f[3]}">${ICONES[f[2]]}</div><b>${esc(f[1])}</b>
${f[4]?'<small>Pede confirmação</small>':''}</button>`).join('')+`</div>`).join(''))}
function escolherFuncao(chave){const f=FUNCAO_POR_CHAVE[chave];if(!f)return;
fluxo.dados={...fluxo.dados,nome:f[1],tipo:'funcao',alvo:chave,icone:f[2],cor:f[3]};passoPrevia()}
function passoPrevia(){const d=fluxo.dados;d.tamanho=d.tamanho||'1x1';
mostrar(`${cabecalho('Como vai ficar','passoTipo()')}
<div class="previa"><div class="card glass${classeTam(d)}" id="previa-card" style="--c:${corSegura(d.cor)}"><div class="ic">${iconeHTML(d)}</div>
<div class="nm">${esc(d.nome)}</div></div>
<div class="campos"><label>Nome do botão</label>
<input id="f-nome" value="${esc(d.nome)}" oninput="fluxo.dados.nome=this.value;document.querySelector('.previa .nm').textContent=this.value">
<label>Tamanho</label><div class="chips" id="f-tamanhos">`+
Object.entries(ROTULO_TAM).map(([v,r])=>
`<button class="${d.tamanho===v?'sel':''}" data-tam="${v}" aria-pressed="${d.tamanho===v}" onclick="trocarTamanho('${v}')">${r}</button>`).join('')+`</div>
<label>Cor</label><div class="cores">`+
CORES.map(c=>`<button style="background:${c}" class="${d.cor===c?'sel':''}" aria-label="Cor ${c}" aria-pressed="${d.cor===c}" onclick="trocarCor('${c}')" title="${c}"></button>`).join('')+`</div>
<details class="avancado"><summary>Opções avançadas</summary>
<div class="icons" style="margin:10px 0">`+
Object.keys(ICONES).map(k=>`<button data-ic="${k}" class="${k===d.icone?'sel':''}" aria-label="Ícone ${k}" aria-pressed="${k===d.icone}" onclick="trocarIcone('${k}')" style="color:var(--mar)">${ICONES[k]}</button>`).join('')+`</div>
<label>Ícone por imagem</label>
<input id="f-upload" type="file" accept="image/png,image/jpeg,image/webp,image/svg+xml"></details>
</div></div>${d.tipo==='funcao'&&FUNCAO_POR_CHAVE[d.alvo]&&FUNCAO_POR_CHAVE[d.alvo][4]
?'<p class="aviso-perigo">Pede confirmação ao tocar.</p>':''}
<p class="erro" id="f-erro-previa"></p>
<div class="bar"><button class="prim" onclick="gravar()">${editando<0?'Criar atalho':'Salvar alterações'}</button>
<button onclick="desenharEditor()">Cancelar</button></div>`)}
function trocarTamanho(v){fluxo.dados.tamanho=v;
document.querySelectorAll('#f-tamanhos button').forEach(b=>
b.classList.toggle('sel',b.dataset.tam===v));
const card=$('#previa-card');
if(card)card.className='card glass'+classeTam(fluxo.dados)}
function trocarCor(c){fluxo.dados.cor=c;
document.querySelectorAll('.cores button').forEach(b=>b.classList.toggle('sel',b.title===c));
const ic=document.querySelector('.previa .ic');if(ic)ic.innerHTML=iconeHTML(fluxo.dados);
const pc=$('#previa-card');if(pc)pc.style.setProperty('--c',corSegura(c))}
function trocarIcone(k){fluxo.dados.icone=k;
document.querySelectorAll('.icons button').forEach(b=>b.classList.toggle('sel',b.dataset.ic===k));
const ic=document.querySelector('.previa .ic');if(ic)ic.innerHTML=iconeHTML(fluxo.dados)}
async function gravar(){const d=fluxo.dados;d.nome=$('#f-nome').value.trim();
if(!d.nome){$('#f-erro-previa').textContent='Dê um nome ao botão para salvar.';return}
const up=$('#f-upload')?.files[0];
if(up){let r=await fetch('/api/icons?name='+encodeURIComponent(up.name),{method:'POST',
headers:cabecalhos(),body:up});
if(r.status===401){const t=await modalToken();if(!t){toast('Sem o token, nada foi alterado');return}
localStorage.setItem('omn9-token',t);
r=await fetch('/api/icons?name='+encodeURIComponent(up.name),{method:'POST',
headers:cabecalhos(),body:up})}
const resp=await r.json().catch(()=>({}));
if(!r.ok){toast(resp.erro||'Erro no upload');return}d.icone='img:'+resp.arquivo}
const tamanho=['2x1','1x2','2x2'].includes(d.tamanho)?d.tamanho:'1x1';
const anterior=editando>=0?cfg.atalhos[editando]:null;
let pos=anterior?{coluna:anterior.coluna||0,linha:anterior.linha||0}
:primeiraLivre(tamanho);
if(anterior&&(pos.coluna>6-tamanho.split('x')[0]||
ocupantes(pos.coluna,pos.linha,tamanho,anterior.id,anterior.pagina).length))
pos=primeiraLivre(tamanho,anterior.id,anterior.pagina);
const a={id:anterior?anterior.id:'a'+Date.now().toString(36),
nome:d.nome,tipo:d.tipo,alvo:d.alvo||'',icone:d.icone||'grid',cor:d.cor||'#3f8f7d',
tamanho,coluna:pos.coluna,linha:pos.linha,
pagina:anterior?(anterior.pagina||paginaAtual):paginaAtual};
const backup=copiaCfg();
if(editando>=0)cfg.atalhos[editando]=a;else cfg.atalhos.push(a);
if(await salvar(backup,false))desenharEditor()}
/* ---- predefinicoes por perfil ----
   Grade pronta por tipo de pessoa: em vez de montar um por um, a pessoa
   escolhe um perfil e aplica (adicionando aos dela ou substituindo).
   Programa do perfil so entra se existir neste PC (com icone real);
   se nao existir, entra a versao web quando houver, ou fica de fora
   avisado na previa -- nunca nasce botao quebrado. */
const PERFIS=[
{id:'essenciais',nome:'Essenciais',descricao:'Os mais usados por quase todo mundo: som, captura, pastas e bloquear.',itens:[
{funcao:'volume_menos',coluna:0,linha:0},{funcao:'mudo',coluna:1,linha:0},
{funcao:'volume_mais',coluna:2,linha:0},{funcao:'play_pause',coluna:3,linha:0},
{funcao:'captura',coluna:4,linha:0},{funcao:'bloquear',coluna:5,linha:0},
{funcao:'explorador',coluna:0,linha:1},{funcao:'downloads',coluna:1,linha:1},
{funcao:'documentos',coluna:2,linha:1},{funcao:'configuracoes',coluna:3,linha:1},
{funcao:'gerenciador_tarefas',coluna:4,linha:1},{funcao:'area_trabalho',coluna:5,linha:1}]},
{id:'programador',nome:'Programador',descricao:'Editor, terminais, GitHub e as teclas do dia a dia de quem programa.',itens:[
{programa:['Visual Studio Code','VS Code'],nome:'VS Code',icone:'code',cor:'#35705f',coluna:0,linha:0,tamanho:'2x2'},
{funcao:'terminal',coluna:2,linha:0},{funcao:'prompt',coluna:3,linha:0},
{site:'https://github.com',nome:'GitHub',icone:'code',cor:'#a98a63',coluna:4,linha:0,tamanho:'2x1'},
{funcao:'captura',coluna:2,linha:1},{funcao:'alternar_janela',coluna:3,linha:1},
{funcao:'explorador',coluna:4,linha:1},{funcao:'gerenciador_tarefas',coluna:5,linha:1},
{tecla:'ctrl+c',nome:'Copiar',icone:'clipboard',cor:'#3f8f7d',coluna:0,linha:2},
{tecla:'ctrl+v',nome:'Colar',icone:'clipboard',cor:'#4da38c',coluna:1,linha:2},
{site:'https://stackoverflow.com',nome:'Stack Overflow',icone:'search',cor:'#d99a45',coluna:2,linha:2,tamanho:'2x1'},
{funcao:'documentos',coluna:4,linha:2},{funcao:'novo_desktop',coluna:5,linha:2}]},
{id:'entretenimento',nome:'Entretenimento',descricao:'Video, musica e os controles de midia na mao.',itens:[
{site:'https://www.youtube.com',nome:'YouTube',icone:'play',cor:'#d96f52',coluna:0,linha:0,tamanho:'2x2'},
{programa:['Spotify'],nome:'Spotify',site:'https://open.spotify.com',icone:'music',cor:'#4da38c',coluna:2,linha:0,tamanho:'2x1'},
{site:'https://www.netflix.com',nome:'Netflix',icone:'video',cor:'#d96f52',coluna:4,linha:0,tamanho:'2x1'},
{funcao:'play_pause',coluna:2,linha:1,tamanho:'2x1'},
{funcao:'faixa_anterior',coluna:4,linha:1},{funcao:'faixa_seguinte',coluna:5,linha:1},
{funcao:'volume_menos',coluna:0,linha:2},{funcao:'mudo',coluna:1,linha:2},
{funcao:'volume_mais',coluna:2,linha:2},{funcao:'game_bar',coluna:3,linha:2},
{funcao:'projetar',coluna:4,linha:2},{funcao:'captura',coluna:5,linha:2}]},
{id:'estudos',nome:'Estudos',descricao:'Documentos, arquivos da aula e ferramentas de estudo.',itens:[
{site:'https://drive.google.com',nome:'Google Drive',icone:'folder',cor:'#d99a45',coluna:0,linha:0,tamanho:'2x1'},
{site:'https://docs.google.com',nome:'Google Docs',icone:'note',cor:'#3f8f7d',coluna:2,linha:0,tamanho:'2x1'},
{funcao:'calculadora',coluna:4,linha:0},{funcao:'bloco_notas',coluna:5,linha:0},
{funcao:'documentos',coluna:0,linha:1},{funcao:'downloads',coluna:1,linha:1},
{funcao:'captura',coluna:2,linha:1},{funcao:'lupa',coluna:3,linha:1},
{funcao:'relogio',coluna:4,linha:1},{funcao:'wifi',coluna:5,linha:1},
{site:'https://www.youtube.com',nome:'YouTube',icone:'play',cor:'#d96f52',coluna:0,linha:2,tamanho:'2x1'},
{tecla:'ctrl+c',nome:'Copiar',icone:'clipboard',cor:'#3f8f7d',coluna:2,linha:2},
{tecla:'ctrl+v',nome:'Colar',icone:'clipboard',cor:'#4da38c',coluna:3,linha:2},
{funcao:'area_trabalho',coluna:4,linha:2},{funcao:'emoji',coluna:5,linha:2}]},
{id:'trabalho',nome:'Trabalho e escritório',descricao:'Office, e-mail, reuniao e pastas do trabalho.',itens:[
{programa:['Microsoft Word','Word'],nome:'Word',site:'https://www.office.com',icone:'note',cor:'#3f8f7d',coluna:0,linha:0,tamanho:'2x1'},
{programa:['Microsoft Excel','Excel'],nome:'Excel',site:'https://www.office.com',icone:'grid',cor:'#4da38c',coluna:2,linha:0,tamanho:'2x1'},
{programa:['Microsoft PowerPoint','PowerPoint'],nome:'PowerPoint',site:'https://www.office.com',icone:'monitor',cor:'#d99a45',coluna:4,linha:0,tamanho:'2x1'},
{programa:['Microsoft Outlook','Outlook'],nome:'Outlook',icone:'note',cor:'#35705f',coluna:0,linha:1},
{programa:['Microsoft Teams','Teams'],nome:'Teams',icone:'video',cor:'#d99a45',coluna:1,linha:1},
{funcao:'documentos',coluna:2,linha:1},{funcao:'downloads',coluna:3,linha:1},
{funcao:'explorador',coluna:4,linha:1},{funcao:'captura',coluna:5,linha:1},
{funcao:'configuracoes',coluna:0,linha:2},{funcao:'wifi',coluna:1,linha:2},
{funcao:'bluetooth',coluna:2,linha:2},{funcao:'projetar',coluna:3,linha:2},
{funcao:'area_trabalho',coluna:4,linha:2},{funcao:'bloquear',coluna:5,linha:2}]},
{id:'jogos',nome:'Jogos',descricao:'Biblioteca, conversa com a galera e controles sem sair do jogo.',itens:[
{programa:['Steam'],nome:'Steam',icone:'game',cor:'#3f8f7d',coluna:0,linha:0,tamanho:'2x2'},
{programa:['Discord'],nome:'Discord',site:'https://discord.com/app',icone:'smile',cor:'#d99a45',coluna:2,linha:0,tamanho:'2x1'},
{funcao:'game_bar',coluna:4,linha:0,tamanho:'2x1'},
{funcao:'volume_menos',coluna:2,linha:1},{funcao:'mudo',coluna:3,linha:1},
{funcao:'volume_mais',coluna:4,linha:1},{funcao:'play_pause',coluna:5,linha:1},
{funcao:'captura',coluna:0,linha:2},{funcao:'projetar',coluna:1,linha:2},
{programa:['Epic Games Launcher','Epic Games'],nome:'Epic Games',icone:'game',cor:'#a98a63',coluna:2,linha:2},
{funcao:'gerenciador_tarefas',coluna:3,linha:2},
{funcao:'faixa_anterior',coluna:4,linha:2},{funcao:'faixa_seguinte',coluna:5,linha:2}]}];
function acharPrograma(candidatos){
const progs=programasCache?programasCache.programas:[];
let melhor=null,melhorNota=0;
for(const p of progs){const nome=semAcento(p.nome);
for(const c of candidatos){const cand=semAcento(c);let nota=0;
if(nome===cand)nota=100;else if(nome.includes(cand))nota=60+cand.length;
else if(cand.includes(nome)&&nome.length>3)nota=40+nome.length;
else if(semAcento(p.comando||'').includes(cand.replace(/ /g,'')))nota=30;
if(nota>melhorNota){melhorNota=nota;melhor=p}}}
return melhorNota>=30?melhor:null}
function resolverPerfil(perfil){
return perfil.itens.map(spec=>{
const pos={coluna:spec.coluna,linha:spec.linha,tamanho:spec.tamanho||'1x1'};
if(spec.funcao){const f=FUNCAO_POR_CHAVE[spec.funcao];
return{entra:true,atalho:{nome:spec.nome||f[1],tipo:'funcao',alvo:spec.funcao,
icone:f[2],cor:spec.cor||f[3],...pos}}}
if(spec.tecla)return{entra:true,atalho:{nome:spec.nome,tipo:'tecla',alvo:spec.tecla,
icone:spec.icone||'key',cor:spec.cor||'#3f8f7d',...pos}};
if(spec.programa){const p=acharPrograma(spec.programa);
if(p)return{entra:true,progId:p.id,atalho:{nome:p.nome,tipo:'programa',alvo:p.comando,
icone:'img:programas/v2/'+p.id+'.png',cor:spec.cor||'#3f8f7d',...pos}};
if(spec.site)return{entra:true,nota:'versão web (programa não encontrado)',
atalho:{nome:spec.nome,tipo:'site',alvo:spec.site,icone:spec.icone||'globe',
cor:spec.cor||'#3f8f7d',...pos}};
return{entra:false,nome:spec.nome,icone:spec.icone||'grid',cor:spec.cor||'#3f8f7d',...pos,
motivo:programasCache?'programa não encontrado neste PC':'não deu para verificar os programas'}}
return{entra:true,atalho:{nome:spec.nome,tipo:'site',alvo:spec.site,
icone:spec.icone||'globe',cor:spec.cor||'#3f8f7d',...pos}}})}
async function passoPredefinicoes(){
mostrar(`${cabecalho('Predefinições','desenharEditor()')}
<p class="sub">Grade pronta pelo seu perfil.</p>
<div id="f-perfis"><p class="sub">Verificando os programas do PC…</p></div>`);
if(!programasCache)programasCache=await buscarProgramas();
const caixa=$('#f-perfis');if(!caixa)return;
caixa.innerHTML=(programasCache?'':'<p class="sub">Programas não verificados neste PC.</p>')+
'<div class="perfis">'+PERFIS.map(perfil=>{
const resolvidos=resolverPerfil(perfil);
const entram=resolvidos.filter(r=>r.entra),fora=resolvidos.filter(r=>!r.entra);
const mini=resolvidos.map(r=>{const a=r.entra?r.atalho:r;
return `<div class="mini${r.entra?'':' fora'}" style="${estiloPos(a)};--c:${corSegura(a.cor)}" title="${esc(a.nome)}">
${iconeHTML(a)}<span>${esc(a.nome)}</span></div>`}).join('');
return `<div class="perfil glass"><h4>${esc(perfil.nome)}</h4>
<p>${esc(perfil.descricao)}</p><div class="mini-grade">${mini}</div>
<details class="ver-atalhos"><summary>Ver atalhos (${entram.length} entram${fora.length?', '+fora.length+' fora':''})</summary>
<div class="entra">${entram.map(r=>esc(r.atalho.nome)
+(r.nota?' ('+esc(r.nota)+')':'')).join(', ')}</div>
${fora.length?`<div class="fora-txt">Fora: ${fora.map(r=>esc(r.nome)).join(', ')}</div>`:''}</details>
<div class="bar"><button class="prim" onclick="aplicarPerfil('${perfil.id}','adicionar')">Adicionar aos meus</button>
<button onclick="aplicarPerfil('${perfil.id}','substituir')">Substituir tudo</button></div></div>`}).join('')+'</div>'}
async function aplicarPerfil(id,modo){
const perfil=PERFIS.find(p=>p.id===id);if(!perfil)return;
const resolvidos=resolverPerfil(perfil).filter(r=>r.entra);
if(!resolvidos.length){toast('Nenhum atalho deste perfil entra neste PC');return}
const chave=a=>a.tipo+'|'+String(a.alvo).toLowerCase()+'|'+semAcento(a.nome);
let novos=resolvidos.map((r,i)=>({...r.atalho,progId:r.progId,
pagina:paginaAtual,id:'p'+Date.now().toString(36)+i}));
let pulados=0;
if(modo==='adicionar'){
const existentes=new Set(cfg.atalhos.map(chave));
const antes=novos.length;
novos=novos.filter(a=>!existentes.has(chave(a)));pulados=antes-novos.length;
if(!novos.length){toast('Esses atalhos já estão na sua grade');return}
const ok=await modalConfirmar('Adicionar predefinição',
`Adicionar ${novos.length} atalhos do perfil ${perfil.nome} abaixo dos seus atuais?`
+(pulados?` ${pulados} já existiam e serão pulados.`:''),'Adicionar',false);
if(!ok)return;
const daPagina=atalhosPagina();
const base=daPagina.length
?daPagina.reduce((m,a)=>Math.max(m,(a.linha||0)+dims(a)[1]),0)+1:0;
novos.forEach(a=>a.linha+=base)}
else{
const ok=await modalConfirmar('Substituir tudo',
`Substituir os atalhos desta página (${atalhosPagina().length}) pelos `
+`${novos.length} atalhos do perfil ${perfil.nome}? Os atalhos atuais serão apagados.`,
'Substituir página',true);
if(!ok)return}
/* garante os icones reais dos programas antes de salvar */
await Promise.allSettled(novos.filter(a=>a.progId).map(a=>
fetch('/api/programas/icone?id='+a.progId,{headers:cabecalhos()})));
novos.forEach(a=>delete a.progId);
const backup=copiaCfg();
cfg.atalhos=modo==='adicionar'?cfg.atalhos.concat(novos):
cfg.atalhos.filter(a=>(a.pagina||paginas()[0].id)!==paginaAtual).concat(novos);
if(await salvar(backup,false,true)){desenharEditor();
toast('Predefinição '+perfil.nome+' aplicada')}}

/* ---- conexao: indicador, heartbeat e reconexao com backoff ---- */
let conexaoEstado='ok',falhasConexao=0,timerHeartbeat=null;
function marcarConexao(estado){const cx=$('#conexao');if(cx)cx.classList.toggle('ok',estado==='ok');conexaoEstado=estado;
const el=$('#conexao'),txt=$('#conexao-txt'),aviso=$('#aviso-conexao');
if(!el)return;
el.className='conexao'+(estado==='ok'?'':estado==='reconectando'?' reconectando':' sem');
txt.textContent=estado==='ok'?'Conectado':
estado==='reconectando'?'Reconectando…':'Sem conexão';
if(estado==='sem'){aviso.classList.add('aberto');
aviso.innerHTML='<b>Não achei o PC.</b> Confira, nesta ordem: '+
'<b>1)</b> o PC está ligado e acordado; <b>2)</b> o Omn9 está aberto '+
'nele (ícone perto do relógio); <b>3)</b> este aparelho está no '+
'<b>mesmo Wi-Fi</b> do PC. Se o endereço do PC mudou, o botão abaixo '+
'tenta os endereços conhecidos. A reconexão é automática e toques '+
'agora não são executados.'+
'<div class="bar" style="margin:12px 0 0">'+
'<button onclick="tentarEnderecosConhecidos(this)">'+
'Tentar endereços conhecidos</button>'+
'<button onclick="verificarEstado()">Tentar de novo</button></div>'}
else aviso.classList.remove('aberto')}
/* Enderecos conhecidos: guarda as origens que ja funcionaram; se o IP
   do PC mudar, tenta cada uma e navega para a que responder. No app
   Android a descoberta UDP faz isso sozinha; isto e para o navegador. */
function guardarEnderecoConhecido(){try{
if(location.hostname==='127.0.0.1'||location.hostname==='localhost')return;
const lista=JSON.parse(localStorage.getItem('omn9-enderecos')||'[]');
const nova=[location.origin,...lista.filter(e=>e!==location.origin)]
.slice(0,5);
localStorage.setItem('omn9-enderecos',JSON.stringify(nova))}catch(_){}}
async function tentarEnderecosConhecidos(botao){
let lista=[];try{lista=JSON.parse(
localStorage.getItem('omn9-enderecos')||'[]')}catch(_){}
lista=lista.filter(e=>e!==location.origin);
if(!lista.length){toast('Nenhum outro endereço conhecido ainda');return}
if(botao)botao.disabled=true;
for(const origem of lista){
try{const ctrl=new AbortController();
const limite=setTimeout(()=>ctrl.abort(),2500);
await fetch(origem+'/api/estado',{mode:'no-cors',signal:ctrl.signal});
clearTimeout(limite);
toast('PC encontrado em '+origem);location.href=origem+'/';return}
catch(_){}}
if(botao)botao.disabled=false;
toast('Nenhum endereço conhecido respondeu — confira o PC e o Wi-Fi')}
async function verificarEstado(){
const ctrl=new AbortController();
const limite=setTimeout(()=>ctrl.abort(),3000);
try{const r=await fetch('/api/estado',{headers:cabecalhos(),
signal:ctrl.signal});clearTimeout(limite);
if(!r.ok)throw new Error(r.status);
estadoServidor=await r.json();
if(estadoServidor.pcNome&&$('#editor').hidden)
$('#sub').textContent='Toque para executar em '+estadoServidor.pcNome;
const btnE=$('#btnEdit');
if(btnE&&$('#editor').hidden)
btnE.style.display=estadoServidor.podeEditar===false?'none':'';
const voltou=falhasConexao>0;falhasConexao=0;marcarConexao('ok');
guardarEnderecoConhecido();verificarVersaoNova();
if(voltou){toast('Conexão com o PC restabelecida');carregar()}
return true}
catch(e){clearTimeout(limite);falhasConexao++;
marcarConexao(falhasConexao<3?'reconectando':'sem');return false}
finally{clearTimeout(timerHeartbeat);
const espera=Math.min(30000,4000*Math.pow(1.6,Math.min(falhasConexao,6)));
timerHeartbeat=setTimeout(verificarEstado,espera)}}
/* ---- pareamento de aparelhos ---- */
function nomeAparelho(){const ua=navigator.userAgent;
if(/iPad|Tablet/i.test(ua))return 'Tablet';
if(/Android/i.test(ua))return 'Celular Android';
if(/iPhone/i.test(ua))return 'iPhone';
return 'Computador'}
/* QR de pareamento: so o PC (localhost/token) gera; o codigo embutido
   e de uso unico e expira em 5 minutos. */
async function carregarQR(idSvg,idCodigo){
const caixa=document.getElementById(idSvg);
try{const r=await fetch('/api/pareamento/qr',{method:'POST',
headers:cabecalhos()});
const d=await r.json().catch(()=>({}));
if(!r.ok)throw new Error(d.erro||r.status);
if(caixa)caixa.innerHTML=d.svg;
const cod=document.getElementById(idCodigo);
if(cod)cod.textContent=d.codigo;
return d}catch(e){
if(caixa)caixa.innerHTML='<p class="sub" style="padding:20px">'+
'QR só aparece no PC. Use o endereço e o código de 6 dígitos.</p>';
return null}}
/* Chegou pelo QR (?parear=123456): pareia sozinho e limpa a URL. */
async function parearPelaURL(){
const codigo=new URLSearchParams(location.search).get('parear');
if(!codigo)return false;
history.replaceState(null,'',location.pathname);
if(credencial())return false;
try{const r=await fetch('/api/pareamento/confirmar',{method:'POST',
headers:{'Content-Type':'application/json'},
body:JSON.stringify({codigo,nome:nomeAparelho()})});
const d=await r.json().catch(()=>({}));
if(!r.ok){toast(d.erro||'Código do QR inválido ou expirado');return false}
guardarCredencial(d.credencial);
toast('Aparelho pareado ✓');return true}
catch(e){toast('Sem resposta do PC');return false}}
let solicitacaoAtual=null;
function mostrarPareamento(){
const _f=$('#ferramentas-painel');if(_f)_f.hidden=true;
$('#painel').innerHTML=`<div class="boas-vindas glass">
<h2>Conectar ao PC</h2>
<p>Toque em conectar e <b>aprove no computador</b> — sem digitar
nada. Um código de 4 dígitos aparece aqui e no PC para você
conferir que é este aparelho.</p>
<label>Nome deste aparelho</label>
<input id="p-nome" value="${esc(nomeAparelho())}" maxlength="60">
<div class="bar" style="margin-top:14px">
<button class="prim" id="p-conectar" onclick="solicitarConexao(this)">
Conectar</button></div>
<div id="p-aguardando" hidden>
<p style="margin-top:16px">Aguardando aprovação no PC…</p>
<div class="qr-codigo" id="p-conferencia">····</div>
<p class="sub">Confira se o mesmo código aparece no computador e
toque em <b>Aprovar</b> lá.</p>
<p class="erro" id="p-erro-sol"></p>
<div class="bar"><button onclick="cancelarSolicitacao()">
Cancelar</button></div></div>
<details style="margin-top:20px"><summary>Outras formas de conectar
</summary>
<p class="sub" style="margin-top:10px">Escaneie o <b>QR code</b>
do PC com a câmera, ou peça um código e digite os
<b>6 dígitos</b> que aparecerem lá.</p>
<div class="bar">
<button onclick="pedirCodigo(this)">Pedir código no PC</button></div>
<div id="p-codigo" hidden>
<label style="margin-top:16px">Código que apareceu no PC</label>
<input id="p-valor" class="codigo-pareamento" inputmode="numeric"
autocomplete="one-time-code" maxlength="6" placeholder="000000">
<p class="erro" id="p-erro"></p>
<div class="bar"><button class="prim" onclick="confirmarCodigo()">Parear</button></div>
</div></details></div>`}
async function solicitarConexao(botao){
botao.disabled=true;
const nonce=(crypto.randomUUID?crypto.randomUUID():
Math.random().toString(36).slice(2)+Date.now())+'-omn9';
try{const r=await fetch('/api/pareamento/solicitar',{method:'POST',
headers:{'Content-Type':'application/json'},
body:JSON.stringify({nome:$('#p-nome').value.trim(),nonce})});
const d=await r.json().catch(()=>({}));
if(!r.ok)throw new Error(d.erro||'Não deu para pedir conexão.');
solicitacaoAtual={id:d.id,nonce};
$('#p-aguardando').hidden=false;
$('#p-conferencia').textContent=d.conferencia;
$('#p-erro-sol').textContent='';
acompanharSolicitacao()}
catch(e){toast(e.message||'Sem resposta do PC')}
finally{botao.disabled=false}}
async function acompanharSolicitacao(){
const atual=solicitacaoAtual;if(!atual)return;
try{const r=await fetch('/api/pareamento/status',{method:'POST',
headers:{'Content-Type':'application/json'},
body:JSON.stringify(atual)});
const d=await r.json().catch(()=>({}));
if(solicitacaoAtual!==atual)return;
if(d.estado==='aprovado'&&d.credencial){
guardarCredencial(d.credencial);solicitacaoAtual=null;
toast('Aparelho conectado ✓');
$('#painel').innerHTML='<div class="grid" id="grid"></div>';
await recarregarTudo();return}
if(d.estado==='recusado'||d.estado==='expirado'){
solicitacaoAtual=null;$('#p-aguardando').hidden=true;
toast(d.estado==='recusado'?'Conexão recusada no PC':
'O pedido expirou. Toque em Conectar para tentar de novo.');
return}}catch(e){}
if(solicitacaoAtual===atual)
setTimeout(acompanharSolicitacao,1500)}
async function cancelarSolicitacao(){
const atual=solicitacaoAtual;solicitacaoAtual=null;
$('#p-aguardando').hidden=true;
if(atual)fetch('/api/pareamento/cancelar',{method:'POST',
headers:{'Content-Type':'application/json'},
body:JSON.stringify(atual)}).catch(()=>{})}
async function pedirCodigo(botao){botao.disabled=true;
try{const r=await fetch('/api/pareamento/pedir',{method:'POST',
headers:{'Content-Type':'application/json'},
body:JSON.stringify({nome:$('#p-nome').value.trim()})});
if(!r.ok)throw new Error(r.status);
$('#p-codigo').hidden=false;$('#p-valor').focus();
toast('Olhe o código no PC e digite aqui')}
catch(e){marcarConexao('sem');toast('Sem resposta do PC')}
finally{botao.disabled=false}}
async function confirmarCodigo(){
const codigo=$('#p-valor').value.trim();
try{const r=await fetch('/api/pareamento/confirmar',{method:'POST',
headers:{'Content-Type':'application/json'},
body:JSON.stringify({codigo,nome:$('#p-nome').value.trim()})});
const d=await r.json().catch(()=>({}));
if(!r.ok){$('#p-erro').textContent=d.erro||'Não deu para parear.';return}
guardarCredencial(d.credencial);
toast('Aparelho pareado');
$('#painel').innerHTML='<div class="grid" id="grid"></div>';
await recarregarTudo()}
catch(e){$('#p-erro').textContent='Sem resposta do PC. Tente de novo.'}}
/* Botao Aparelhos do cabecalho (e ?aparelhos=1, que a bandeja do
   .exe abre): direto na tela de pareamento, sem passar pelo editor. */
function abrirAparelhos(){
if($('#editor').hidden)abrirEditor();
reorganizando=false;passoAparelhos('fecharEditor()')}
async function passoAparelhos(voltar='desenharEditor()'){
mostrar(`${cabecalho('Aparelhos',voltar)}
<p class="sub">Quem pode comandar o PC, e até onde.</p>
<div id="solicitacoes-pendentes"></div>
<h3 style="margin:18px 0 4px">Parear novo aparelho</h3>
<p class="sub"><b>Jeito fácil:</b> abra o Omn9 no celular/tablet,
toque neste PC e aprove o pedido aqui em cima. Ou escaneie o QR
code com a câmera — abre já pareando.</p>
<div class="qr-caixa"><div class="qr-svg" id="qr-aparelhos">
<p class="sub" style="padding:20px">Gerando QR…</p></div>
<div><p>Ou digite este código no aparelho:</p>
<div class="qr-codigo" id="codigo-aparelhos">······</div>
<p class="sub">Vale 5 minutos e só uma vez.</p>
<div class="bar"><button class="prim"
onclick="carregarQR('qr-aparelhos','codigo-aparelhos')">
Gerar novo QR</button></div></div></div>
<h3 style="margin:22px 0 4px">Aparelhos pareados</h3>
<div id="lista-aparelhos"><p class="sub">Carregando…</p></div>`);
carregarQR('qr-aparelhos','codigo-aparelhos');
await listarAparelhos();acompanharSolicitacoes()}
let timerSolicitacoes=null;
async function acompanharSolicitacoes(){
const caixa=document.getElementById('solicitacoes-pendentes');
if(!caixa)return;
try{const r=await fetch('/api/aparelhos',{headers:cabecalhos()});
if(r.ok){const d=await r.json();
const lista=d.solicitacoes||[];
caixa.innerHTML=lista.length?
'<h3 style="margin:18px 0 4px">Pedidos de conexão</h3>'+lista.map(x=>
`<div class="aparelho-linha"><div class="grow">
<b>${esc(x.nome)}</b> quer se conectar
<small>Confira o código no aparelho: <b>${esc(x.conferencia)}</b>
· expira em ${x.expiraEmSegundos}s</small></div>
<button class="prim" onclick="decidirSolicitacao('${x.id}',true)">
Aprovar</button>
<button class="perigo" onclick="decidirSolicitacao('${x.id}',false)">
Recusar</button></div>`).join(''):''}}catch(e){}
clearTimeout(timerSolicitacoes);
timerSolicitacoes=setTimeout(acompanharSolicitacoes,2000)}
async function decidirSolicitacao(id,aprovar){
const r=await fetch('/api/pareamento/'+(aprovar?'aprovar':'recusar'),
{method:'POST',headers:cabecalhos({'Content-Type':'application/json'}),
body:JSON.stringify({id})});
const d=await r.json().catch(()=>({}));
toast(r.ok?(aprovar?'Aparelho conectado ✓':'Pedido recusado'):
(d.erro||'Não consegui decidir'));
acompanharSolicitacoes();if(r.ok&&aprovar)listarAparelhos()}
async function listarAparelhos(){
let r=await fetch('/api/aparelhos',{headers:cabecalhos()});
if(r.status===401){const t=await modalToken();if(!t){
$('#lista-aparelhos').innerHTML='<p class="sub">Sem autorização para ver.</p>';return}
localStorage.setItem('omn9-token',t);
r=await fetch('/api/aparelhos',{headers:cabecalhos()})}
if(!r.ok){$('#lista-aparelhos').innerHTML='<p class="sub">Não consegui listar.</p>';return}
const d=await r.json();
$('#lista-aparelhos').innerHTML=d.aparelhos.length?d.aparelhos.map(a=>
`<div class="aparelho-linha"><div class="grow"><b>${esc(a.nome)}</b>
<small>Pareado em ${new Date(a.criado*1000).toLocaleDateString('pt-BR')}</small>
<div class="aparelho-perms">
<label>Permissão <select onchange="permissaoAparelho('${a.id}',{permissao:this.value})">
<option value="executar"${a.permissao==='executar'?' selected':''}>Só executar</option>
<option value="editar"${a.permissao==='editar'?' selected':''}>Executar e editar</option>
</select></label>
<label><input type="checkbox"${a.bloquearDestrutivas?' checked':''}
onchange="permissaoAparelho('${a.id}',{bloquearDestrutivas:this.checked})">
Sem destrutivas</label>
<label><input type="checkbox"${a.familia?' checked':''}
onchange="permissaoAparelho('${a.id}',{familia:this.checked})">
Modo família</label></div></div>
<button class="perigo" onclick="revogarAparelho('${a.id}','${esc(a.nome)}')">Revogar</button></div>`).join('')
:'<p class="sub">Nenhum aparelho pareado ainda.</p>';
}
async function permissaoAparelho(id,mudanca){
const r=await fetch('/api/aparelhos/permissao',{method:'POST',
headers:cabecalhos({'Content-Type':'application/json'}),
body:JSON.stringify({id,...mudanca})});
const d=await r.json().catch(()=>({}));
toast(r.ok?'Permissão atualizada':(d.erro||'Não consegui atualizar'));
if(r.ok)listarAparelhos()}
async function revogarAparelho(id,nome){
if(!await modalConfirmar('Revogar aparelho',
`"${nome}" perde o acesso ao PC na hora. Para voltar, precisa parear de novo.`,'Revogar',true))return;
const r=await fetch('/api/aparelhos/revogar',{method:'POST',
headers:cabecalhos({'Content-Type':'application/json'}),
body:JSON.stringify({id})});
toast(r.ok?'Aparelho revogado':'Não consegui revogar');
if(r.ok)listarAparelhos()}
async function gerarCodigoAqui(){
await fetch('/api/pareamento/pedir',{method:'POST',
headers:{'Content-Type':'application/json'},body:'{}'});
listarAparelhos()}
/* ---- primeiro uso guiado + tour ---- */
/* Tela que o leigo ve ao abrir o .exe pela primeira vez (o navegador
   abre sozinho nela): o que e, endereco grande para o celular/tablet,
   passo a passo curto do pareamento e atalhos para comecar. */
function mostrarBoasVindasPC(){
const _f=$('#ferramentas-painel');if(_f)_f.hidden=true;
const endereco=estadoServidor.enderecoRede||location.origin;
const semAparelho=estadoServidor.aparelhos===0;
$('#painel').innerHTML=`<div class="boas-vindas glass">
<h2>Omn9 está rodando ✓</h2>
<p>Este PC agora pode ser comandado pelo <b>celular ou tablet</b>,
no mesmo Wi-Fi. O Omn9 fica no ícone perto do relógio; pode fechar
esta aba depois de conectar.</p>
<p><b>Jeito mais fácil:</b> aponte a câmera do celular/tablet para
este QR code — ele abre o painel já pareando:</p>
<div class="qr-caixa"><div class="qr-svg" id="qr-boas-vindas">
<p class="sub" style="padding:20px">Gerando QR…</p></div>
<div><p>Sem câmera? Abra este endereço no aparelho e digite o código:</p>
<div class="endereco-grande"><code id="endereco-pc">${esc(endereco)}</code>
<button aria-label="Copiar endereço do Omn9" onclick="copiarEndereco()">Copiar</button></div>
<p>Código de verificação:</p>
<div class="qr-codigo" id="codigo-boas-vindas">······</div>
<p class="sub">Vale 5 minutos e só uma vez.
<button onclick="carregarQR('qr-boas-vindas','codigo-boas-vindas')">Gerar novo QR</button></p>
</div></div>
<p>Depois de pareado, o aparelho fica salvo — não precisa repetir.
Para parear outro, gere um QR novo aqui ou em
Editar → Aparelhos.</p>
${semAparelho?'':'<p>Você já tem aparelho pareado — esta tela é só um atalho.</p>'}
<div class="bar" style="margin-top:16px">
<button class="prim" onclick="comecarComPredefinicao()">Escolher predefinição</button>
<button onclick="comecarComQuestionario()">Montar minha grade ideal ✨</button>
<button onclick="comecarEditor()">Abrir o editor</button>
<button onclick="fecharBoasVindasPC()">Ir ao painel</button></div>
<p style="margin-top:14px">Dica: no celular, use
<b>Adicionar à tela inicial</b> para abrir em tela cheia, como app.</p>
</div>`;
carregarQR('qr-boas-vindas','codigo-boas-vindas')}
async function copiarEndereco(){
const texto=$('#endereco-pc')?.textContent||'';
try{await navigator.clipboard.writeText(texto);toast('Endereço copiado')}
catch(_){toast('Selecione o endereço e copie: '+texto)}}
async function comecarEditor(){
$('#painel').innerHTML='<div class="grid" id="grid"></div>';
await concluirPrimeiroUso();abrirEditor()}
async function fecharBoasVindasPC(){
await concluirPrimeiroUso();
$('#painel').innerHTML='<div class="grid" id="grid"></div>';desenhar()}
function mostrarBoasVindas(){
const _f=$('#ferramentas-painel');if(_f)_f.hidden=true;
$('#painel').innerHTML=`<div class="boas-vindas glass">
<h2>Bem-vindo ao Omn9</h2>
<p>Sua grade de botões para comandar o PC pelo tablet ou celular.
Para começar sem montar um por um, escolha uma <b>predefinição</b>
pelo seu perfil — dá para mudar tudo depois.</p>
<div class="bar" style="margin-top:16px">
<button class="prim" onclick="comecarComPredefinicao()">Escolher predefinição</button>
<button onclick="comecarDoZero()">Começar do zero</button>
<button onclick="mostrarTour(true)">Ver tour rápido</button></div>
<p style="margin-top:16px">Ou responda um questionário rápido e o Omn9
monta uma <b>grade ideal</b> para você conferir antes de aplicar.</p>
<div class="bar"><button onclick="comecarComQuestionario()">Montar minha grade ideal ✨</button></div></div>`}
async function comecarComQuestionario(){
$('#painel').innerHTML='<div class="grid" id="grid"></div>';
await concluirPrimeiroUso();abrirEditor();passoQuestionario()}
async function concluirPrimeiroUso(){
if(!cfg.primeiroUso)return;
cfg.primeiroUso=false;
await salvar(null,false,true)}
async function comecarComPredefinicao(){
$('#painel').innerHTML='<div class="grid" id="grid"></div>';
await concluirPrimeiroUso();abrirEditor();passoPredefinicoes()}
async function comecarDoZero(){
$('#painel').innerHTML='<div class="grid" id="grid"></div>';
await concluirPrimeiroUso();desenhar();mostrarTour(false)}
function mostrarTour(voltarBoasVindas){
const html=`<div class="boas-vindas glass"><h2>Tour rápido</h2>
<div class="tour-passos">
<div><b>Tocar</b> num atalho executa no PC.</div>
<div><b>Segurar</b> (ou botão direito): editar, tamanho, apagar.</div>
<div><b>Reorganizar</b>: arraste; os vizinhos abrem espaço.</div>
<div><b>Puxar a borda</b>: muda o tamanho.</div>
<div><b>Páginas</b>: deslize ou toque nas abas. <b>Busca</b> acha pelo nome.</div>
<div><b>Desfazer</b>: em Backup, ou Ctrl+Z (sobrevive a fechar tudo).</div>
<div><b>Não achou o PC?</b> PC ligado e acordado, Omn9 aberto nele
(ícone perto do relógio) e mesmo Wi-Fi. No app Android a descoberta
é automática; no navegador, o aviso de sem conexão tenta os
endereços conhecidos.</div>
<div><b>Tema</b>: em Configurações, alterna entre maré baixa (areia clara) e maré da noite.</div>
</div><div class="bar"><button class="prim" onclick="fecharTour(${voltarBoasVindas?'true':'false'})">Entendi</button></div></div>`;
if($('#editor').hidden){const _f=$('#ferramentas-painel');if(_f)_f.hidden=true;
$('#painel').innerHTML=html}else mostrar(html)}
function fecharTour(voltarBoasVindas){
if(!$('#editor').hidden){desenharEditor();return}
$('#painel').innerHTML='<div class="grid" id="grid"></div>';desenhar();
if(voltarBoasVindas&&cfg.primeiroUso)mostrarBoasVindas()}
function mostrarAjuda(){mostrarTour(false)}
/* ---- grade ideal por questionario (regras locais, previa editavel) ---- */
let propostaIdeal=null;
function passoQuestionario(){
mostrar(`${cabecalho('Grade ideal ✨','desenharEditor()')}
<p class="sub">4 perguntas. Você confere antes de aplicar.</p>
<label>1. Uso principal</label>
<div class="quest-opcoes" id="q-uso">
${[['programar','Programar'],['estudos','Estudar'],['trabalho','Trabalhar / escritório'],
['jogos','Jogar'],['midia','Mídia e vídeo'],['casa','Uso geral em casa']]
.map(([v,r],i)=>`<label><input type="radio" name="q-uso" value="${v}"${i===5?' checked':''}>${r}</label>`).join('')}
</div>
<label>2. Quantidade</label>
<div class="quest-opcoes">
<label><input type="radio" name="q-qtd" value="poucos" checked>Poucos (até 12)</label>
<label><input type="radio" name="q-qtd" value="muitos">Muitos (até 18)</label></div>
<div class="quest-opcoes">
<label><input type="checkbox" id="q-energia">3. Incluir energia (desligar/reiniciar)</label>
<label><input type="checkbox" id="q-consentimento" checked>4. Usar programas instalados (não sai do PC)</label></div>
<div class="bar"><button class="prim" onclick="gerarGradeIdeal()">Montar minha grade</button></div>
<div id="q-previa"></div>`)}
async function gerarGradeIdeal(){
const uso=document.querySelector('input[name=q-uso]:checked')?.value||'casa';
const qtd=document.querySelector('input[name=q-qtd]:checked')?.value||'poucos';
const corpo={uso,quantidade:qtd,energia:$('#q-energia').checked,
consentimentoProgramas:$('#q-consentimento').checked};
$('#q-previa').innerHTML='<p class="sub">Montando…</p>';
try{const r=await fetch('/api/questionario',{method:'POST',
headers:cabecalhos({'Content-Type':'application/json'}),
body:JSON.stringify(corpo)});
const d=await r.json().catch(()=>({}));
if(!r.ok){$('#q-previa').innerHTML='<p class="erro">'+
esc(d.erro||'Não deu para montar a grade.')+'</p>';return}
propostaIdeal=d;desenharPreviaIdeal()}
catch(e){marcarConexao('sem');
$('#q-previa').innerHTML='<p class="erro">Sem conexão com o PC.</p>'}}
function desenharPreviaIdeal(){
const caixa=$('#q-previa');if(!caixa||!propostaIdeal)return;
const mini=propostaIdeal.atalhos.map(a=>
`<div class="mini" style="${estiloPos(a,{coluna:a.coluna||0,linha:a.linha||0})};--c:${corSegura(a.cor)}" title="${esc(a.nome)}">
${iconeHTML(a)}<span>${esc(a.nome)}</span></div>`).join('');
caixa.innerHTML=`<h4 style="margin:18px 0 6px">Prévia — página
“${esc(propostaIdeal.pagina.nome)}” (${propostaIdeal.atalhos.length} atalhos)</h4>
${propostaIdeal.explicacao.map(t=>`<p class="sub">${esc(t)}</p>`).join('')}
<div class="mini-grade">${mini}</div>
<div class="quest-opcoes">${propostaIdeal.atalhos.map(a=>
`<label><input type="checkbox" checked data-ideal="${esc(a.id)}">
<span><b>${esc(a.nome)}</b> — ${esc(a.motivo||'')}</span></label>`).join('')}</div>
<p class="sub">Desmarque o que não quiser. Vira página nova; dá para desfazer.</p>
<div class="bar"><button class="prim" onclick="aplicarGradeIdeal()">Aplicar grade ideal</button>
<button onclick="passoQuestionario()">Refazer respostas</button></div>`}
async function aplicarGradeIdeal(){
if(!propostaIdeal)return;
const marcados=new Set([...document.querySelectorAll('[data-ideal]:checked')]
.map(el=>el.dataset.ideal));
const escolhidos=propostaIdeal.atalhos.filter(a=>marcados.has(a.id));
if(!escolhidos.length){toast('Marque pelo menos um atalho');return}
if(paginas().length>=12){toast('Máximo de 12 páginas; apague uma antes');return}
/* garante icones reais dos programas antes de salvar */
await Promise.allSettled(escolhidos.filter(a=>
(a.icone||'').startsWith('img:programas/v2/')).map(a=>
fetch('/icons/'+a.icone.slice(4),{headers:cabecalhos()})));
const backup=copiaCfg();
cfg.paginas.push(propostaIdeal.pagina);
escolhidos.forEach(a=>{const{ motivo,...limpo}=a;cfg.atalhos.push(limpo)});
paginaAtual=propostaIdeal.pagina.id;
localStorage.setItem('omn9-pagina',paginaAtual);
propostaIdeal=null;
if(await salvar(backup,false,true)){desenhar();desenharEditor();
toast('Grade ideal aplicada na página nova')}}
/* ---- exportar / importar ---- */
/* Backup inteiro: o servidor embute os icones personalizados no JSON. */
async function exportarGrade(){
let dados=cfg;
try{const r=await fetch('/api/exportar',{headers:cabecalhos()});
if(r.ok)dados=await r.json()}catch(_){}
const blob=new Blob([JSON.stringify(dados,null,2)],{type:'application/json'});
const a=document.createElement('a');
a.href=URL.createObjectURL(blob);a.download='omn9-atalhos.json';a.click();
setTimeout(()=>URL.revokeObjectURL(a.href),4000);
toast('Grade exportada com os ícones')}
async function importarGrade(input){
const arq=input.files[0];input.value='';if(!arq)return;
let dados;
try{dados=JSON.parse(await arq.text())}
catch(e){toast('Arquivo inválido: não é um JSON da grade');return}
if(!dados||!Array.isArray(dados.atalhos)){
toast('Arquivo inválido: faltam os atalhos');return}
if(!await modalConfirmar('Importar grade',
`Substituir seus ${cfg.atalhos.length} atalhos pelos ${dados.atalhos.length} do arquivo? Dá para desfazer depois.`,'Importar',true))return;
const backup=copiaCfg();
cfg={atalhos:dados.atalhos,paginas:dados.paginas||cfg.paginas,
primeiroUso:false,icones:dados.icones||undefined};
garantirPaginaAtual();
desenhar();if(!$('#editor').hidden)desenharEditor();
const okImp=await salvar(backup);delete cfg.icones;
if(okImp)toast('Grade importada com os ícones')}

/* PWA instalavel: casca em cache, tela cheia ao adicionar a tela
   inicial; manter tela acesa enquanto o painel esta aberto. */
if('serviceWorker' in navigator)
navigator.serviceWorker.register('/sw.js').catch(()=>{});
let wakeLock=null;
async function manterTelaAcesa(){
try{if('wakeLock' in navigator&&document.visibilityState==='visible')
wakeLock=await navigator.wakeLock.request('screen')}catch(_){}}
document.addEventListener('visibilitychange',()=>{
if(document.visibilityState==='visible')manterTelaAcesa()});
manterTelaAcesa();
verificarEstado().then(()=>carregar());
</script></body></html>"""

MANIFESTO = {
    "name": "Omn9", "short_name": "Omn9",
    "description": "Painel de atalhos que comanda o PC pelo Wi-Fi",
    "start_url": "/", "scope": "/", "display": "fullscreen",
    "orientation": "any", "background_color": "#f3e7d3",
    "theme_color": "#f3e7d3",
    "icons": [
        {"src": "/icons/icon-192.png", "sizes": "192x192",
         "type": "image/png", "purpose": "any"},
        {"src": "/icons/icon-512.png", "sizes": "512x512",
         "type": "image/png", "purpose": "any maskable"},
    ],
}

# Service worker minimo: guarda a casca (pagina/logo/icones do app) para
# abrir rapido e em tela cheia ao adicionar a tela inicial. A grade e as
# acoes (/api/) vao sempre a rede -- nunca executa de cache.
SERVICE_WORKER = """
const CASCA='omn9-casca-v15';
self.addEventListener('install',e=>{e.waitUntil(
caches.open(CASCA).then(c=>c.addAll(['/','/logo.png',
'/icons/icon-192.png','/icons/icon-512.png'])).then(()=>self.skipWaiting()))});
self.addEventListener('activate',e=>{e.waitUntil(
caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==CASCA)
.map(k=>caches.delete(k)))).then(()=>self.clients.claim()))});
self.addEventListener('fetch',e=>{
const u=new URL(e.request.url);
if(u.pathname.startsWith('/api/')||e.request.method!=='GET')return;
e.respondWith(fetch(e.request).then(r=>{
const copia=r.clone();
caches.open(CASCA).then(c=>c.put(e.request,copia));return r;
}).catch(()=>caches.match(e.request)))});
"""

# ---------- servidor ----------
class Handler(http.server.BaseHTTPRequestHandler):
    # HTTP/1.1: reaproveita a conexao entre toques (sem reconectar a
    # cada botao). responder() sempre manda Content-Length.
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def setup(self):
        super().setup()
        try:
            self.request.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        except OSError:
            pass

    def responder(self, codigo, corpo, tipo="application/json; charset=utf-8"):
        if isinstance(corpo, (dict, list)):
            corpo = json.dumps(corpo, ensure_ascii=False).encode("utf-8")
        elif isinstance(corpo, str):
            corpo = corpo.encode("utf-8")
        self.send_response(codigo)
        self.send_header("Content-Type", tipo)
        self.send_header("Content-Length", str(len(corpo)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(corpo)

    def _autorizado_query(self, parsed):
        q = parse_qs(parsed.query)
        if pode_usar(self):
            return True
        if secrets.compare_digest(q.get("t", [""])[0], TOKEN):
            return True
        credencial = q.get("c", [""])[0]
        if credencial:
            h = _hash_credencial(credencial)
            return any(secrets.compare_digest(str(a.get("hash", "")), h)
                       for a in _carregar_aparelhos())
        return False

    def do_GET(self):
        parsed = urlparse(self.path)
        rota = parsed.path
        if rota in ("/", "/editor"):
            return self.responder(200, PAGINA, "text/html; charset=utf-8")
        if rota == "/manifest.webmanifest":
            return self.responder(200, MANIFESTO,
                                  "application/manifest+json; charset=utf-8")
        if rota == "/sw.js":
            return self.responder(200, SERVICE_WORKER,
                                  "text/javascript; charset=utf-8")
        if rota == "/api/estado":
            # Heartbeat + quem e voce: a pagina usa para o indicador de
            # conexao e para saber se precisa parear. Nao expoe a grade.
            pareado = pode_usar(self)
            aparelho = aparelho_do_pedido(self)
            return self.responder(200, {
                "ok": True, "pareado": pareado, "local": _eh_local(self),
                "pcNome": nome_pc(), "podeEditar": pode_editar(self),
                "permissoes": permissoes_aparelho(aparelho),
                "versao": VERSAO, "urlVersao": URL_VERSAO or None,
                "atualizacao": estado_atualizacao()
                if pode_atualizar(self) else None,
                "enderecoRede": f"http://{ip_local()}:{PORT}",
                "aparelhos": len(_carregar_aparelhos())
                if _eh_local(self) else None,
                "primeiroUso": bool(carregar_config().get("primeiroUso"))
                if pareado else False})
        if rota == "/api/config":
            if not pode_usar(self):
                return self.responder(401, {"erro": "aparelho nao pareado",
                                            "pareamento": True})
            return self.responder(200, carregar_config())
        if rota == "/api/exportar":
            if not pode_usar(self):
                return self.responder(401, {"erro": "aparelho nao pareado",
                                            "pareamento": True})
            return self.responder(200, exportar_com_icones())
        if rota == "/api/aparelhos":
            if not pode_atualizar(self):
                return self.responder(401, {"erro":
                    "Atualizar é só no PC ou num aparelho pareado "
                    "com permissão de editar."})
            lista = [{**{k: a.get(k) for k in
                         ("id", "nome", "criado", "ultimo")},
                      **permissoes_aparelho(a)}
                     for a in _carregar_aparelhos()]
            pendente = codigo_pendente()
            return self.responder(200, {"aparelhos": lista,
                "solicitacoes": solicitacoes_pendentes(),
                "codigoPendente": pendente["codigo"] if pendente else None})
        if rota == "/api/programas":
            # Lista de programas instalados e sensivel: mesmo criterio da edicao.
            if not pode_editar(self):
                return self.responder(401, {"erro": "aparelho nao pareado", "pareamento": True})
            dados = detectar_programas()
            # Nao expoe caminhos internos desnecessarios para a pagina.
            publicos = [{k: p[k] for k in ("id", "nome", "fonte", "categoria", "comando")}
                        for p in dados["programas"]]
            return self.responder(200, {"programas": publicos, "aviso": dados["aviso"]})
        if rota == "/api/programas/icone":
            q = parse_qs(parsed.query)
            # <img> nao manda cabecalho: aceita token/credencial na query.
            if not self._autorizado_query(parsed):
                return self.responder(401, {"erro": "aparelho nao pareado"})
            arq = icone_programa(q.get("id", [""])[0])
            if arq is None:
                return self.responder(404, {"erro": "icone nao encontrado"})
            return self.responder(200, arq.read_bytes(), "image/png")
        if rota == "/logo.png":
            logo = RECURSOS / "logo-omn9-transparente.png"
            if logo.exists():
                return self.responder(200, logo.read_bytes(), "image/png")
            return self.responder(404, {"erro": "logo nao encontrada"})
        if rota == "/logo.webp":
            logo = RECURSOS / "logo-omn9.webp"
            if logo.exists():
                return self.responder(200, logo.read_bytes(), "image/webp")
            return self.responder(404, {"erro": "logo nao encontrada"})
        if rota in ("/icons/icon-192.png", "/icons/icon-512.png",
                    "/icons/favicon-32.png", "/icons/apple-touch-icon.png"):
            arq = RECURSOS / "icons" / Path(rota).name
            if arq.is_file():
                return self.responder(200, arq.read_bytes(), "image/png")
            return self.responder(404, {"erro": "icone nao encontrado"})
        if rota == "/favicon.ico":
            arq = RECURSOS / "favicon.ico"
            if arq.is_file():
                return self.responder(200, arq.read_bytes(), "image/x-icon")
            return self.responder(404, {"erro": "icone nao encontrado"})
        if rota.startswith("/icons/"):
            if not self._autorizado_query(parsed):
                return self.responder(401, {"erro": "aparelho nao pareado"})
            # Atalho antigo com icone borrado (programas/<id>.png): serve
            # a versao HD da v2, extraindo na hora se ainda nao houver.
            m = re.fullmatch(r"/icons/programas/([0-9a-f]{12})\.png", rota)
            if m:
                arq = icone_programa(m.group(1))
                if arq is not None:
                    return self.responder(200, arq.read_bytes(), "image/png")
                return self.responder(404, {"erro": "icone nao encontrado"})
            # Aceita subpasta (icons/programas/v2/<id>.png), sem sair de icons/.
            arq = (ICONS_DIR / unquote(rota[7:])).resolve()
            if not arq.is_file():
                # Icone padrao empacotado no .exe (vscode/chrome).
                arq = (RECURSOS / "icons" / unquote(rota[7:])).resolve()
            if (ICONS_DIR.resolve() in arq.parents
                    or (RECURSOS / "icons").resolve() in arq.parents) \
                    and arq.is_file():
                tipos = {".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg",
                         ".webp": "image/webp", ".svg": "image/svg+xml"}
                return self.responder(200, arq.read_bytes(), tipos.get(arq.suffix.lower(), "application/octet-stream"))
            return self.responder(404, {"erro": "icone nao encontrado"})
        return self.responder(404, {"erro": "rota nao encontrada"})

    def do_POST(self):
        parsed = urlparse(self.path)
        rota = parsed.path
        tamanho = int(self.headers.get("Content-Length") or 0)
        corpo = self.rfile.read(tamanho) if tamanho else b""
        if rota in ("/api/pareamento/solicitar", "/api/pareamento/status",
                    "/api/pareamento/cancelar", "/api/pareamento/aprovar",
                    "/api/pareamento/recusar"):
            try:
                dados = json.loads(corpo.decode("utf-8") or "{}")
            except Exception:
                return self.responder(400, {"erro": "JSON invalido"})
            if rota == "/api/pareamento/solicitar":
                resposta, erro, status = criar_solicitacao(
                    self, dados.get("nome", ""), dados.get("nonce", ""))
                if erro:
                    return self.responder(status, {"erro": erro})
                return self.responder(200, {"ok": True, **resposta})
            if rota == "/api/pareamento/status":
                return self.responder(200, status_solicitacao(
                    dados.get("id", ""), dados.get("nonce", "")))
            if rota == "/api/pareamento/cancelar":
                return self.responder(200, cancelar_solicitacao(
                    dados.get("id", ""), dados.get("nonce", "")))
            # Aprovar/recusar: so o dono, no PC ou com token admin.
            if not pode_atualizar(self):
                return self.responder(401, {"erro":
                    "Atualizar é só no PC ou num aparelho pareado "
                    "com permissão de editar."})
            funcao = (aprovar_solicitacao if rota.endswith("aprovar")
                      else recusar_solicitacao)
            resposta, erro, status = funcao(dados.get("id", ""))
            if erro:
                return self.responder(status, {"erro": erro})
            return self.responder(200, resposta)
        if rota == "/api/pareamento/pedir":
            # O codigo aparece so no PC (console/bandeja/pagina local);
            # quem pede nao recebe o codigo na resposta.
            try:
                dados = json.loads(corpo.decode("utf-8") or "{}")
            except Exception:
                dados = {}
            novo_codigo_pareamento(dados.get("nome", ""))
            return self.responder(200, {"ok": True,
                "mensagem": "Codigo de 6 digitos no PC; vale 5 minutos"})
        if rota == "/api/pareamento/qr":
            # QR so aparece no PC (localhost) ou com token: ele carrega
            # o codigo de uso unico que pareia quem escanear.
            if not pode_atualizar(self):
                return self.responder(401, {"erro":
                    "Atualizar é só no PC ou num aparelho pareado "
                    "com permissão de editar."})
            par = gerar_pareamento_qr()
            return self.responder(200, {"ok": True,
                "codigo": par["codigo"], "url": par["url"],
                "svg": qr_svg(par["url"]), "expiraEm": 300})
        if rota == "/api/pareamento/confirmar":
            try:
                dados = json.loads(corpo.decode("utf-8"))
            except Exception:
                return self.responder(400, {"erro": "JSON invalido"})
            credencial, erro, status = confirmar_pareamento(
                self, dados.get("codigo", ""), dados.get("nome", ""))
            if erro:
                return self.responder(status, {"erro": erro})
            return self.responder(200, {"ok": True,
                                        "credencial": credencial})
        if rota == "/api/aparelhos/revogar":
            if not pode_atualizar(self):
                return self.responder(401, {"erro":
                    "Atualizar é só no PC ou num aparelho pareado "
                    "com permissão de editar."})
            try:
                dados = json.loads(corpo.decode("utf-8"))
            except Exception:
                return self.responder(400, {"erro": "JSON invalido"})
            with _pareamento_lock:
                lista = _carregar_aparelhos()
                nova = [a for a in lista if a.get("id") != dados.get("id")]
                if len(nova) == len(lista):
                    return self.responder(404, {"erro": "aparelho nao encontrado"})
                _salvar_aparelhos(nova)
            return self.responder(200, {"ok": True})
        if rota == "/api/aparelhos/permissao":
            if not pode_atualizar(self):
                return self.responder(401, {"erro":
                    "Atualizar é só no PC ou num aparelho pareado "
                    "com permissão de editar."})
            try:
                dados = json.loads(corpo.decode("utf-8"))
            except Exception:
                return self.responder(400, {"erro": "JSON invalido"})
            with _pareamento_lock:
                lista = _carregar_aparelhos()
                alvo = next((a for a in lista
                             if a.get("id") == dados.get("id")), None)
                if alvo is None:
                    return self.responder(404,
                                          {"erro": "aparelho nao encontrado"})
                if dados.get("permissao") in ("executar", "editar"):
                    alvo["permissao"] = dados["permissao"]
                if "bloquearDestrutivas" in dados:
                    alvo["bloquearDestrutivas"] = bool(
                        dados["bloquearDestrutivas"])
                if "familia" in dados:
                    alvo["familia"] = bool(dados["familia"])
                _salvar_aparelhos(lista)
            return self.responder(200, {"ok": True,
                                        **permissoes_aparelho(alvo)})
        if rota.startswith("/api/atualizacao/"):
            # Atualizar o programa do PC e decisao do dono: so local
            # ou token administrativo, nunca aparelho pareado comum.
            if not pode_atualizar(self):
                return self.responder(401, {"erro":
                    "Atualizar é só no PC ou num aparelho pareado "
                    "com permissão de editar."})
            try:
                dados = json.loads(corpo.decode("utf-8") or "{}")
            except Exception:
                dados = {}
            if rota == "/api/atualizacao/estado":
                return self.responder(200, estado_atualizacao())
            if rota == "/api/atualizacao/verificar":
                return self.responder(200, verificar_atualizacao(manual=True))
            if rota == "/api/atualizacao/aplicar":
                resultado = aplicar_atualizacao()
                return self.responder(200 if resultado.get("ok") else 409,
                                      resultado)
            if rota == "/api/atualizacao/silenciar":
                prefs = carregar_preferencias()
                prefs["versaoSilenciada"] = dados.get("versao")
                salvar_preferencias(prefs)
                return self.responder(200, {"ok": True})
            if rota == "/api/atualizacao/preferencia":
                prefs = carregar_preferencias()
                prefs["verificarAtualizacoes"] = bool(dados.get("automatica", True))
                salvar_preferencias(prefs)
                return self.responder(200, {"ok": True,
                    "automatica": prefs["verificarAtualizacoes"]})
            return self.responder(404, {"erro": "rota nao encontrada"})
        if rota == "/api/questionario":
            if not pode_editar(self):
                return self.responder(403, {
                    "erro": "este aparelho nao tem permissao de editar"})
            try:
                dados = json.loads(corpo.decode("utf-8") or "{}")
            except Exception:
                return self.responder(400, {"erro": "JSON invalido"})
            programas = (detectar_programas()["programas"]
                         if dados.get("consentimentoProgramas") else None)
            return self.responder(
                200, gerar_grade_questionario(dados, programas))
        if rota == "/api/config":
            if not pode_editar(self):
                if pode_usar(self):
                    return self.responder(403, {
                        "erro": "este aparelho so pode executar; "
                                "editar foi bloqueado pelo dono do PC"})
                return self.responder(401, {"erro": "aparelho nao pareado", "pareamento": True})
            try:
                dados = json.loads(corpo.decode("utf-8"))
            except Exception:
                return self.responder(400, {"erro": "JSON invalido"})
            icones = dados.pop("icones", None)
            dados.pop("versaoOmn9", None)
            erro = validar_config(dados)
            if erro:
                return self.responder(400, {"erro": erro})
            if self.headers.get("X-Omn9-Desfazendo") != "1":
                registrar_historico(carregar_config())
            gravados = restaurar_icones(icones)
            salvar_config(dados)
            return self.responder(200, {"ok": True,
                                        "iconesRestaurados": gravados})
        if rota == "/api/desfazer":
            if not pode_editar(self):
                return self.responder(403, {
                    "erro": "este aparelho nao tem permissao de editar"})
            anterior = desfazer_historico()
            if anterior is None:
                return self.responder(404,
                                      {"erro": "nada para desfazer"})
            return self.responder(200, {"ok": True, "config": anterior})
        if rota == "/api/icons":
            if not pode_editar(self):
                return self.responder(401, {"erro": "aparelho nao pareado", "pareamento": True})
            nome = Path(parse_qs(parsed.query).get("name", ["icone.png"])[0]).name
            nome = re.sub(r"[^A-Za-z0-9._-]", "_", nome)
            if Path(nome).suffix.lower() not in (".png", ".jpg", ".jpeg", ".webp", ".svg"):
                return self.responder(400, {"erro": "formato nao suportado (PNG/JPG/WebP/SVG)"})
            if not corpo or len(corpo) > 2 * 1024 * 1024:
                return self.responder(400, {"erro": "imagem vazia ou maior que 2 MB"})
            ICONS_DIR.mkdir(exist_ok=True)
            destino, n = ICONS_DIR / nome, 1
            while destino.exists():
                destino = ICONS_DIR / f"{Path(nome).stem}-{n}{Path(nome).suffix}"; n += 1
            destino.write_bytes(corpo)
            return self.responder(200, {"ok": True, "arquivo": destino.name})
        if rota.startswith("/api/action/"):
            if not pode_usar(self):
                return self.responder(401, {"erro": "aparelho nao pareado",
                                            "pareamento": True})
            aid = unquote(rota[len("/api/action/"):])
            atalho = next((a for a in carregar_config()["atalhos"] if a.get("id") == aid), None)
            if atalho is None:
                return self.responder(404, {"erro": "atalho nao encontrado"})
            pode, erro_perm = pode_executar(self, atalho)
            if not pode:
                return self.responder(403, {"erro": erro_perm})
            if not IS_WINDOWS:
                return self.responder(500, {"erro": "acoes so executam no "
                                      "Windows (servidor em modo de teste)"})
            try:
                validar_acao(atalho)
            except Exception as e:
                return self.responder(500, {"erro": str(e)})
            # Responde na hora e executa em thread: abrir programa lento
            # nao segura a pagina nem o proximo toque.
            def _rodar():
                try:
                    executar(atalho)
                except Exception as e:
                    print(f"[Omn9] acao {aid} falhou ({e})")
            threading.Thread(target=_rodar, daemon=True).start()
            return self.responder(200, {"ok": True, "aceito": True})
        return self.responder(404, {"erro": "rota nao encontrada"})

def ip_local():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80)); ip = s.getsockname()[0]; s.close()
        return ip
    except Exception:
        return "127.0.0.1"


# ---------- janela nativa de pareamento (tkinter, stdlib) ----------
# Ao executar o Omn9.exe, o pareamento acontece numa janelinha do
# proprio programa -- nao no navegador -- com cara de aplicativo do
# computador: logo, QR grande, codigo de 6 digitos e endereco. A
# janela roda em thread propria dedicada (o tkinter exige que quem
# cria a janela rode o mainloop dela); HTTP e bandeja seguem nas suas
# threads, sem travar. Fechar a janela nao encerra nada: o Omn9
# continua na bandeja. Segunda chamada foca a janela existente, sem
# duplicar. Se o tkinter falhar/ausente, quem chamou cai para o
# comportamento antigo (navegador), sem derrubar o servidor.
_janela_lock = threading.Lock()
_janela_thread = None
_janela_fila = None
_janela_ok = False

def mostrar_janela_pareamento():
    """Abre (ou foca) a janela nativa de pareamento.
    Retorna True se a janela esta de pe; False pede fallback."""
    global _janela_thread, _janela_fila, _janela_ok
    if not IS_WINDOWS:
        return False
    with _janela_lock:
        if _janela_thread is not None and _janela_thread.is_alive():
            _janela_fila.put("focar")
            return True
        fila = queue.Queue()
        pronta = threading.Event()
        _janela_fila = fila
        _janela_ok = False
        _janela_thread = threading.Thread(
            target=_rodar_janela_pareamento, args=(fila, pronta),
            daemon=True, name="omn9-janela-pareamento")
        _janela_thread.start()
    pronta.wait(5)
    with _janela_lock:
        return bool(_janela_ok and _janela_thread is not None
                    and _janela_thread.is_alive())

def fechar_janela_pareamento():
    with _janela_lock:
        if _janela_thread is not None and _janela_thread.is_alive():
            _janela_fila.put("fechar")

def _rodar_janela_pareamento(fila, pronta):
    global _janela_thread, _janela_ok
    try:
        import tkinter as tk
    except Exception:
        pronta.set()
        with _janela_lock:
            if _janela_thread is threading.current_thread():
                _janela_thread = None
        return
    # Identidade "Mare baixa": fundo de areia, tinta marrom quente,
    # botoes em verde-agua (aprovar/destaque) e coral suave (recusar).
    FUNDO, SUPERFICIE = "#f3e7d3", "#f7efe0"
    TEXTO, SECUNDARIO, ACENTO = "#40342a", "#6f5f4f", "#35705f"
    AREIA_CLARA, CORAL, CORAL_TEXTO = "#fdf6e7", "#f6cdbb", "#7a2e1c"
    estado = {"codigo": None, "expira": 0.0, "conectado": False}
    try:
        raiz = tk.Tk()
        raiz.title("Omn9")
        raiz.configure(bg=FUNDO)
        raiz.resizable(False, False)
        try:
            ico = RECURSOS / "omn9.ico"
            if ico.exists():
                raiz.iconbitmap(str(ico))
        except Exception:
            pass
        corpo = tk.Frame(raiz, bg=FUNDO, padx=30, pady=24)
        corpo.pack()
        logo = None
        try:
            logo = tk.PhotoImage(
                file=str(RECURSOS / "logo-omn9-transparente.png"))
            # Reduz para caber em ~220px de largura sem presumir as
            # dimensoes do arquivo (a logo pode trocar de tamanho).
            fator = max(1, (logo.width() + 219) // 220)
            if fator > 1:
                logo = logo.subsample(fator, fator)
            tk.Label(corpo, image=logo, bg=FUNDO).pack(pady=(0, 6))
        except Exception:
            logo = None
            tk.Label(corpo, text="Omn9", bg=FUNDO, fg=TEXTO,
                     font=("Segoe UI", 26, "bold")).pack(pady=(0, 6))
        tk.Label(corpo, text="Conecte seu aparelho", bg=FUNDO, fg=TEXTO,
                 font=("Segoe UI", 16, "bold")).pack()
        tk.Label(corpo, bg=FUNDO, fg=SECUNDARIO, wraplength=300,
                 justify="center", font=("Segoe UI", 10),
                 text="Abra o Omn9 no celular ou tablet, no mesmo "
                      "Wi-Fi, toque neste computador e aprove o "
                      "pedido aqui. Ou aponte a câmera para o QR code."
                 ).pack(pady=(4, 14))
        area_pedidos = tk.Frame(corpo, bg=FUNDO)
        area_pedidos.pack(fill="x")
        tela_qr = tk.Canvas(corpo, width=264, height=264, bg="#ffffff",
                            highlightthickness=0)
        tela_qr.pack()
        rotulo_status = tk.Label(corpo, bg=FUNDO, fg=ACENTO,
                                 font=("Segoe UI", 10, "bold"))
        rotulo_status.pack(pady=(10, 0))
        tk.Label(corpo, text="ou digite o código no aparelho",
                 bg=FUNDO, fg=SECUNDARIO,
                 font=("Segoe UI", 10)).pack(pady=(8, 0))
        rotulo_codigo = tk.Label(corpo, text="······", bg=FUNDO,
                                 fg=TEXTO, font=("Segoe UI", 26, "bold"))
        rotulo_codigo.pack()
        rotulo_endereco = tk.Label(corpo, text="", bg=FUNDO,
                                   fg=SECUNDARIO, font=("Segoe UI", 10))
        rotulo_endereco.pack()
        rotulo_validade = tk.Label(corpo, text="", bg=FUNDO,
                                   fg=SECUNDARIO, font=("Segoe UI", 9))
        rotulo_validade.pack(pady=(2, 14))

        def desenhar_qr(url):
            matriz = qr_matriz(url)
            lado = len(matriz) + 8  # zona de silencio de 4 modulos
            escala = max(1, 264 // lado)
            origem = (264 - escala * lado) // 2
            tela_qr.delete("all")
            tela_qr.create_rectangle(0, 0, 264, 264, fill="#ffffff",
                                     outline="")
            for y, linha in enumerate(matriz):
                x = 0
                while x < len(linha):
                    if linha[x]:
                        fim = x
                        while fim < len(linha) and linha[fim]:
                            fim += 1
                        tela_qr.create_rectangle(
                            origem + (x + 4) * escala,
                            origem + (y + 4) * escala,
                            origem + (fim + 4) * escala,
                            origem + (y + 5) * escala,
                            fill="#40342a", outline="")
                        x = fim
                    else:
                        x += 1

        def renovar():
            par = gerar_pareamento_qr()
            estado.update(codigo=par["codigo"], expira=par["expira"],
                          conectado=False)
            desenhar_qr(par["url"])
            rotulo_status.configure(text="")
            rotulo_codigo.configure(
                text=f"{par['codigo'][:3]} {par['codigo'][3:]}")
            rotulo_endereco.configure(text=par["endereco"])

        def focar():
            raiz.deiconify()
            raiz.lift()
            raiz.attributes("-topmost", True)
            raiz.after(600, lambda: raiz.attributes("-topmost", False))
            raiz.focus_force()
            # Codigo vencido ou ja usado: quem reabriu quer parear.
            if estado["conectado"] or time.time() >= estado["expira"] - 15:
                renovar()

        def fechar():
            raiz.destroy()

        botoes = tk.Frame(corpo, bg=FUNDO)
        botoes.pack()
        def botao(texto, comando, destaque=False):
            return tk.Button(
                botoes, text=texto, command=comando, cursor="hand2",
                relief="flat", borderwidth=0, padx=14, pady=7,
                font=("Segoe UI", 10, "bold" if destaque else "normal"),
                bg=ACENTO if destaque else SUPERFICIE,
                fg=AREIA_CLARA if destaque else TEXTO,
                activebackground="#2f7263" if destaque else "#ecdcc0",
                activeforeground=AREIA_CLARA if destaque else TEXTO)
        botao("Abrir painel",
              lambda: os.startfile(f"http://127.0.0.1:{PORT}"),
              destaque=True).pack(side="left", padx=(0, 8))
        botao("Novo código", renovar).pack(side="left", padx=(0, 8))
        botao("Fechar", fechar).pack(side="left")
        tk.Label(corpo, bg=FUNDO, fg=SECUNDARIO, wraplength=300,
                 justify="center", font=("Segoe UI", 9),
                 text="Fechar esta janela não desliga o Omn9 — "
                      "ele continua na bandeja, perto do relógio."
                 ).pack(pady=(14, 0))
        raiz.protocol("WM_DELETE_WINDOW", fechar)
        raiz.bind("<Escape>", lambda _e: fechar())

        pedidos_mostrados = {"assinatura": None}
        def atualizar_pedidos():
            pedidos = solicitacoes_pendentes()
            assinatura = tuple((x["id"], x["conferencia"])
                               for x in pedidos)
            if assinatura == pedidos_mostrados["assinatura"]:
                return
            pedidos_mostrados["assinatura"] = assinatura
            for filho in area_pedidos.winfo_children():
                filho.destroy()
            for pedido in pedidos:
                caixa = tk.Frame(area_pedidos, bg=SUPERFICIE, padx=14,
                                 pady=12)
                caixa.pack(fill="x", pady=(0, 12))
                tk.Label(caixa, bg=SUPERFICIE, fg=TEXTO,
                         wraplength=300, justify="center",
                         font=("Segoe UI", 11, "bold"),
                         text=f"{pedido['nome']} quer se conectar"
                         ).pack()
                tk.Label(caixa, bg=SUPERFICIE, fg=SECUNDARIO,
                         wraplength=300, justify="center",
                         font=("Segoe UI", 10),
                         text="Confira se este código aparece no "
                              f"aparelho: {pedido['conferencia']}"
                         ).pack(pady=(2, 10))
                linha = tk.Frame(caixa, bg=SUPERFICIE)
                linha.pack()
                def decidir(aprovar, pid=pedido["id"]):
                    if aprovar:
                        aprovar_solicitacao(pid)
                        estado["conectado"] = True
                        rotulo_status.configure(
                            text="Aparelho conectado ✓")
                        rotulo_validade.configure(
                            text="Para parear outro, toque em Novo código.")
                    else:
                        recusar_solicitacao(pid)
                    pedidos_mostrados["assinatura"] = None
                    atualizar_pedidos()
                tk.Button(linha, text="Aprovar", cursor="hand2",
                          relief="flat", borderwidth=0, padx=18, pady=7,
                          font=("Segoe UI", 10, "bold"), bg=ACENTO,
                          fg=AREIA_CLARA, activebackground="#2f7263",
                          activeforeground=AREIA_CLARA,
                          command=lambda: decidir(True)
                          ).pack(side="left", padx=(0, 8))
                tk.Button(linha, text="Recusar", cursor="hand2",
                          relief="flat", borderwidth=0, padx=18, pady=7,
                          font=("Segoe UI", 10), bg=CORAL,
                          fg=CORAL_TEXTO, activebackground="#eda184",
                          activeforeground=CORAL_TEXTO,
                          command=lambda: decidir(False)).pack(side="left")

        def relogio():
            atualizar_pedidos()
            # Validade na tela e renovacao automatica ao vencer; se o
            # codigo foi usado, comemora em vez de trocar o QR.
            if estado["conectado"]:
                pass
            elif codigo_pendente() is None:
                estado["conectado"] = True
                rotulo_status.configure(text="Aparelho conectado ✓")
                rotulo_validade.configure(
                    text="Para parear outro, toque em Novo código.")
            else:
                resta = int(estado["expira"] - time.time())
                if resta <= 0:
                    renovar()
                else:
                    rotulo_validade.configure(
                        text=f"Código válido por {resta // 60}:"
                             f"{resta % 60:02d} — renova sozinho.")
            raiz.after(1000, relogio)

        def escutar_fila():
            try:
                while True:
                    comando = fila.get_nowait()
                    if comando == "focar":
                        focar()
                    elif comando == "fechar":
                        fechar()
                        return
            except queue.Empty:
                pass
            raiz.after(120, escutar_fila)

        renovar()
        raiz.update_idletasks()
        x = max(0, (raiz.winfo_screenwidth() - raiz.winfo_width()) // 2)
        y = max(0, (raiz.winfo_screenheight() - raiz.winfo_height()) // 2)
        raiz.geometry(f"+{x}+{y}")
        focar()
        relogio()
        escutar_fila()
        with _janela_lock:
            _janela_ok = True
        pronta.set()
        raiz.mainloop()
    except Exception as erro:
        print(f"Janela de pareamento indisponivel ({erro}).", flush=True)
        pronta.set()
    finally:
        with _janela_lock:
            if _janela_thread is threading.current_thread():
                _janela_thread = None
                _janela_ok = False

# ---------- bandeja do sistema + autostart (Windows, so ctypes) ----------
# O .exe roda sem janela de console: servidor em thread + icone na
# bandeja (Shell_NotifyIcon via ctypes, sem dependencia nova). Menu:
# abrir painel, mostrar endereco/codigo de pareamento, iniciar com o
# Windows (registro HKCU\...\Run), sair. Fora do Windows nao faz nada.
def _autostart_ativo():
    if not IS_WINDOWS:
        return False
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER,
                r"Software\Microsoft\Windows\CurrentVersion\Run") as k:
            winreg.QueryValueEx(k, "Omn9")
        return True
    except OSError:
        return False

def _autostart_definir(ligar):
    import winreg
    caminho = (f'"{sys.executable}"' if CONGELADO else
               f'"{sys.executable}" "{Path(__file__).resolve()}" --bandeja')
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            0, winreg.KEY_SET_VALUE) as k:
        if ligar:
            winreg.SetValueEx(k, "Omn9", 0, winreg.REG_SZ, caminho)
        else:
            try:
                winreg.DeleteValue(k, "Omn9")
            except OSError:
                pass

def _rodar_bandeja(servidor_http):
    """Loop de mensagens Win32 com icone na bandeja. So Windows."""
    import ctypes.wintypes as wt
    user32 = ctypes.windll.user32
    shell32 = ctypes.windll.shell32
    kernel32 = ctypes.windll.kernel32
    # argtypes/restype em tudo: sem isso, ctypes assume int de 32 bits
    # para argumentos e retorno, e handle de 64 bits (hInstance, HWND,
    # HMENU, HICON) estoura com OverflowError no CreateWindowExW.
    kernel32.GetModuleHandleW.argtypes = [wt.LPCWSTR]
    kernel32.GetModuleHandleW.restype = wt.HINSTANCE
    user32.RegisterClassW.argtypes = [ctypes.c_void_p]
    user32.RegisterClassW.restype = wt.UINT
    user32.CreateWindowExW.argtypes = [wt.DWORD, wt.LPCWSTR, wt.LPCWSTR,
        wt.DWORD, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
        wt.HWND, ctypes.c_void_p, wt.HINSTANCE, ctypes.c_void_p]
    user32.CreateWindowExW.restype = wt.HWND
    user32.DefWindowProcW.argtypes = [wt.HWND, wt.UINT, wt.WPARAM,
                                      wt.LPARAM]
    user32.DefWindowProcW.restype = ctypes.c_ssize_t
    user32.MessageBoxW.argtypes = [wt.HWND, wt.LPCWSTR, wt.LPCWSTR, wt.UINT]
    user32.MessageBoxW.restype = ctypes.c_int
    user32.CreatePopupMenu.argtypes = []
    user32.CreatePopupMenu.restype = ctypes.c_void_p
    user32.AppendMenuW.argtypes = [ctypes.c_void_p, wt.UINT,
                                   ctypes.c_size_t, wt.LPCWSTR]
    user32.AppendMenuW.restype = wt.BOOL
    user32.GetCursorPos.argtypes = [ctypes.POINTER(wt.POINT)]
    user32.GetCursorPos.restype = wt.BOOL
    user32.SetForegroundWindow.argtypes = [wt.HWND]
    user32.SetForegroundWindow.restype = wt.BOOL
    user32.TrackPopupMenu.argtypes = [ctypes.c_void_p, wt.UINT,
        ctypes.c_int, ctypes.c_int, ctypes.c_int, wt.HWND, ctypes.c_void_p]
    # Com TPM_RETURNCMD (0x0100) o retorno e o ID escolhido (0 = nenhum),
    # nao BOOL, e o Windows NAO manda WM_COMMAND. Ignorar esse retorno
    # era o bug: clicar em "Sair" (e nos outros itens) nao fazia nada.
    user32.TrackPopupMenu.restype = ctypes.c_int
    user32.DestroyMenu.argtypes = [ctypes.c_void_p]
    user32.DestroyMenu.restype = wt.BOOL
    user32.DestroyWindow.argtypes = [wt.HWND]
    user32.DestroyWindow.restype = wt.BOOL
    user32.PostQuitMessage.argtypes = [ctypes.c_int]
    user32.PostQuitMessage.restype = None
    user32.LoadImageW.argtypes = [wt.HINSTANCE, wt.LPCWSTR, wt.UINT,
                                  ctypes.c_int, ctypes.c_int, wt.UINT]
    user32.LoadImageW.restype = ctypes.c_void_p
    user32.LoadIconW.argtypes = [wt.HINSTANCE, ctypes.c_void_p]
    user32.LoadIconW.restype = wt.HICON
    user32.GetMessageW.argtypes = [ctypes.POINTER(wt.MSG), wt.HWND,
                                   wt.UINT, wt.UINT]
    user32.GetMessageW.restype = ctypes.c_int
    user32.TranslateMessage.argtypes = [ctypes.POINTER(wt.MSG)]
    user32.TranslateMessage.restype = wt.BOOL
    user32.DispatchMessageW.argtypes = [ctypes.POINTER(wt.MSG)]
    user32.DispatchMessageW.restype = ctypes.c_ssize_t
    shell32.Shell_NotifyIconW.argtypes = [wt.DWORD, ctypes.c_void_p]
    shell32.Shell_NotifyIconW.restype = wt.BOOL
    WM_TRAY = 0x0400 + 1
    WM_COMMAND = 0x0111
    NIM_ADD, NIM_MODIFY, NIM_DELETE = 0, 1, 2
    NIF_MESSAGE, NIF_ICON, NIF_TIP, NIF_INFO = 1, 2, 4, 0x10
    ID_ABRIR, ID_CODIGO, ID_AUTOSTART, ID_SAIR, ID_PAREAR = \
        1001, 1002, 1003, 1004, 1005
    ID_ATUALIZAR, ID_ATUALIZACAO_AUTO = 1006, 1007

    class NOTIFYICONDATA(ctypes.Structure):
        # Estrutura completa (com balao de notificacao no fim).
        _fields_ = [("cbSize", wt.DWORD), ("hWnd", wt.HWND),
                    ("uID", wt.UINT), ("uFlags", wt.UINT),
                    ("uCallbackMessage", wt.UINT), ("hIcon", wt.HICON),
                    ("szTip", wt.WCHAR * 128), ("dwState", wt.DWORD),
                    ("dwStateMask", wt.DWORD), ("szInfo", wt.WCHAR * 256),
                    ("uTimeout", wt.UINT), ("szInfoTitle", wt.WCHAR * 64),
                    ("dwInfoFlags", wt.DWORD)]

    def mostrar_info():
        codigo = novo_codigo_pareamento()
        texto = (f"No tablet/celular (mesmo Wi-Fi):\n"
                 f"http://{ip_local()}:{PORT}\n\n"
                 f"Codigo de pareamento: {codigo}\n"
                 f"(vale 5 minutos; digite no aparelho)\n\n"
                 f"Token administrativo: {TOKEN}")
        user32.MessageBoxW(None, texto, "Omn9", 0x40)

    def abrir_painel():
        os.startfile(f"http://127.0.0.1:{PORT}")

    def abrir_pareamento():
        # Janelinha nativa do programa, com QR; navegador so como
        # reserva se o tkinter nao estiver disponivel.
        if not mostrar_janela_pareamento():
            os.startfile(f"http://127.0.0.1:{PORT}/?aparelhos=1")

    def remover_icone(hwnd):
        nid = NOTIFYICONDATA()
        nid.cbSize = ctypes.sizeof(NOTIFYICONDATA)
        nid.hWnd = hwnd
        nid.uID = 1
        shell32.Shell_NotifyIconW(NIM_DELETE, ctypes.byref(nid))

    def mostrar_balao(titulo, texto):
        nid = NOTIFYICONDATA()
        nid.cbSize = ctypes.sizeof(NOTIFYICONDATA)
        nid.hWnd = hwnd_bandeja[0]
        nid.uID = 1
        nid.uFlags = NIF_INFO
        nid.szInfoTitle = titulo[:63]
        nid.szInfo = texto[:255]
        nid.dwInfoFlags = 1  # NIIF_INFO
        shell32.Shell_NotifyIconW(NIM_MODIFY, ctypes.byref(nid))

    hwnd_bandeja = [None]
    global _notificar_bandeja
    _notificar_bandeja = mostrar_balao

    def executar_comando(hwnd, cmd):
        if cmd == ID_ABRIR:
            abrir_painel()
        elif cmd == ID_PAREAR:
            abrir_pareamento()
        elif cmd == ID_CODIGO:
            mostrar_info()
        elif cmd == ID_AUTOSTART:
            _autostart_definir(not _autostart_ativo())
        elif cmd == ID_ATUALIZAR:
            threading.Thread(target=lambda: verificar_atualizacao(
                manual=True), daemon=True).start()
        elif cmd == ID_ATUALIZACAO_AUTO:
            prefs = carregar_preferencias()
            prefs["verificarAtualizacoes"] = not prefs.get(
                "verificarAtualizacoes", True)
            salvar_preferencias(prefs)
        elif cmd == ID_SAIR:
            fechar_janela_pareamento()
            # Encerra de verdade: tira o icone ja, destroi a janela
            # (WM_DESTROY posta o quit) e o fim do loop abaixo para o
            # servidor HTTP e sai do processo com os._exit.
            remover_icone(hwnd)
            if not user32.DestroyWindow(hwnd):
                user32.PostQuitMessage(0)

    WNDPROC = ctypes.WINFUNCTYPE(ctypes.c_ssize_t, wt.HWND, wt.UINT,
                                 wt.WPARAM, wt.LPARAM)
    def proc(hwnd, msg, wparam, lparam):
        if msg == WM_TRAY and lparam == 0x0405:  # clique no balao
            abrir_painel()
            return 0
        if msg == WM_TRAY and lparam in (0x0205, 0x0202):  # botao direito/esq. solto
            if lparam == 0x0202:
                abrir_painel()
                return 0
            menu = user32.CreatePopupMenu()
            user32.AppendMenuW(menu, 0, ID_ABRIR, "Abrir painel")
            user32.AppendMenuW(menu, 0, ID_PAREAR,
                               "Parear aparelho (QR code)")
            user32.AppendMenuW(menu, 0, ID_CODIGO,
                               "Endereco e codigo de pareamento")
            user32.AppendMenuW(menu, 0x800, 0, None)
            user32.AppendMenuW(menu, 0x8 if _autostart_ativo() else 0,
                               ID_AUTOSTART, "Iniciar com o Windows")
            user32.AppendMenuW(menu, 0, ID_ATUALIZAR,
                               "Verificar atualizações")
            user32.AppendMenuW(
                menu,
                0x8 if carregar_preferencias().get(
                    "verificarAtualizacoes", True) else 0,
                ID_ATUALIZACAO_AUTO, "Buscar atualizações automaticamente")
            user32.AppendMenuW(menu, 0x800, 0, None)
            user32.AppendMenuW(menu, 0, ID_SAIR, "Sair")
            pt = wt.POINT()
            user32.GetCursorPos(ctypes.byref(pt))
            user32.SetForegroundWindow(hwnd)
            # TPM_RETURNCMD | TPM_RIGHTBUTTON: o ID escolhido volta no
            # retorno (sem WM_COMMAND); despacha aqui mesmo.
            escolhido = user32.TrackPopupMenu(menu, 0x0100 | 0x0002,
                                              pt.x, pt.y, 0, hwnd, None)
            user32.DestroyMenu(menu)
            if escolhido:
                executar_comando(hwnd, escolhido)
            return 0
        if msg == WM_COMMAND:
            executar_comando(hwnd, wparam & 0xFFFF)
            return 0
        if msg == 0x0002:  # WM_DESTROY
            remover_icone(hwnd)
            user32.PostQuitMessage(0)
            return 0
        return user32.DefWindowProcW(hwnd, msg, wparam, lparam)

    callback = WNDPROC(proc)  # manter referencia viva
    class WNDCLASS(ctypes.Structure):
        _fields_ = [("style", wt.UINT), ("lpfnWndProc", WNDPROC),
                    ("cbClsExtra", ctypes.c_int), ("cbWndExtra", ctypes.c_int),
                    ("hInstance", wt.HINSTANCE), ("hIcon", wt.HICON),
                    ("hCursor", wt.HANDLE), ("hbrBackground", wt.HANDLE),
                    ("lpszMenuName", wt.LPCWSTR), ("lpszClassName", wt.LPCWSTR)]
    wc = WNDCLASS()
    wc.lpfnWndProc = callback
    wc.hInstance = kernel32.GetModuleHandleW(None)
    wc.lpszClassName = "Omn9Bandeja"
    user32.RegisterClassW(ctypes.byref(wc))
    hwnd = user32.CreateWindowExW(0, "Omn9Bandeja", "Omn9", 0,
                                  0, 0, 0, 0, None, None, wc.hInstance, None)
    hwnd_bandeja[0] = hwnd
    icone = None
    ico = RECURSOS / "omn9.ico"
    if ico.exists():
        icone = user32.LoadImageW(None, str(ico), 1, 0, 0, 0x10 | 0x40)
    if not icone:
        icone = user32.LoadIconW(None, 32512)  # IDI_APPLICATION
    nid = NOTIFYICONDATA()
    nid.cbSize = ctypes.sizeof(NOTIFYICONDATA)
    nid.hWnd = hwnd
    nid.uID = 1
    nid.uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP
    nid.uCallbackMessage = WM_TRAY
    nid.hIcon = icone
    nid.szTip = "Omn9 — painel de atalhos"
    shell32.Shell_NotifyIconW(NIM_ADD, ctypes.byref(nid))
    msg = wt.MSG()
    while user32.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
        user32.TranslateMessage(ctypes.byref(msg))
        user32.DispatchMessageW(ctypes.byref(msg))
    # "Sair" de verdade: para o HTTP e sai do processo. Sem o os._exit,
    # threads de conexao keep-alive do tablet (HTTP/1.1) e a descoberta
    # UDP seguravam o processo vivo mesmo com o icone removido, e so o
    # Gerenciador de Tarefas encerrava o Omn9.
    try:
        servidor_http.shutdown()
        servidor_http.server_close()
    finally:
        os._exit(0)

def iniciar():
    ICONS_DIR.mkdir(exist_ok=True)
    carregar_config()
    servidor_http = None
    limite_porta = time.time() + (
        30 if os.environ.get("OMN9_AGUARDAR_PORTA") == "1"
        or "--atualizado" in sys.argv else 0)
    while True:
        try:
            servidor_http = http.server.ThreadingHTTPServer(
                ("0.0.0.0", PORT), Handler)
            break
        except OSError:
            if time.time() >= limite_porta:
                raise
            time.sleep(0.4)  # processo antigo ainda saindo
    # Conexoes keep-alive nao podem segurar o processo ao sair.
    servidor_http.daemon_threads = True
    servidor_http.block_on_close = False
    print("Omn9 rodando.")
    print(f"  Neste PC:  http://127.0.0.1:{PORT}")
    print(f"  No tablet: http://{ip_local()}:{PORT}  (mesmo Wi-Fi)")
    print(f"  Nome na rede: {nome_pc()} "
          f"(descoberta UDP na porta {PORTA_DESCOBERTA})")
    threading.Thread(target=_responder_descoberta, daemon=True).start()
    threading.Thread(target=_laco_atualizacoes, daemon=True).start()
    threading.Thread(target=_limpar_exe_antigo, daemon=True).start()
    print(f"  Token administrativo: {TOKEN}")
    if IS_WINDOWS:
        threading.Thread(target=_carregar_user32, daemon=True).start()
        threading.Thread(target=detectar_programas, daemon=True).start()
    # .exe ou --bandeja: sem janela preta, icone na bandeja do sistema.
    if IS_WINDOWS and (CONGELADO or "--bandeja" in sys.argv):
        threading.Thread(target=servidor_http.serve_forever,
                         daemon=True).start()
        # Primeira abertura (ou nenhum aparelho pareado ainda): abre a
        # janelinha nativa de pareamento (QR), para o leigo nao ficar
        # olhando para a bandeja sem saber o que fazer -- sem jogar a
        # pessoa no navegador. Sem tkinter, reserva: boas-vindas web.
        # Quem ja usa (aparelho pareado e boas-vindas ja vistas) nao
        # e incomodado.
        try:
            precisa_boas_vindas = (
                bool(carregar_config().get("primeiroUso"))
                or not _carregar_aparelhos())
            if precisa_boas_vindas and not BOAS_VINDAS_FILE.exists():
                BOAS_VINDAS_FILE.write_text("1", encoding="utf-8")
                def _abrir_boas_vindas():
                    time.sleep(1.2)
                    try:
                        if not mostrar_janela_pareamento():
                            os.startfile(
                                f"http://127.0.0.1:{PORT}/?boasvindas=1")
                    except Exception:
                        pass
                threading.Thread(target=_abrir_boas_vindas,
                                 daemon=True).start()
        except Exception:
            pass
        try:
            _rodar_bandeja(servidor_http)
        except Exception as erro:
            # Bandeja e conforto, nao o produto: se ela falhar, o
            # servidor continua rodando sem icone em vez de cair todo.
            print(f"Bandeja indisponivel ({erro}); servidor segue sem ela.")
            try:
                threading.Event().wait()
            except KeyboardInterrupt:
                servidor_http.shutdown()
    else:
        print("  Feche esta janela para parar. Pode minimizar.")
        servidor_http.serve_forever()

if __name__ == "__main__":
    iniciar()
