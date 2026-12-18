package br.omn9.app

/**
 * Catálogo do painel, espelhado do servidor (servidor.py): as chaves
 * de função são as mesmas de FUNCOES_EXEC, os nomes de ícone são os
 * mesmos de ICONES e as cores são as mesmas do painel. O aplicativo
 * nativo e o painel do PC mostram a mesma grade, então o catálogo
 * precisa ser o mesmo dos dois lados.
 */

/** Uma função pronta do Windows (tipo "funcao", alvo = chave). */
internal data class FuncaoPronta(
    val chave: String,
    val nome: String,
    val icone: String,
    val cor: String,
    /** Pede confirmação antes de executar (desligar, reiniciar…). */
    val perigo: Boolean = false
)

/** Funções prontas agrupadas, na mesma ordem do painel. */
internal val FUNCOES_CATALOGO: List<Pair<String, List<FuncaoPronta>>> = listOf(
    "Som e mídia" to listOf(
        FuncaoPronta("volume_mais", "Volume +", "volup", "#3f8f7d"),
        FuncaoPronta("volume_menos", "Volume -", "voldown", "#3f8f7d"),
        FuncaoPronta("mudo", "Mudo", "mute", "#d97f57"),
        FuncaoPronta("play_pause", "Play / Pausar", "pause", "#4da38c"),
        FuncaoPronta("faixa_seguinte", "Próxima faixa", "next", "#4da38c"),
        FuncaoPronta("faixa_anterior", "Faixa anterior", "prev", "#4da38c"),
        FuncaoPronta("parar_midia", "Parar mídia", "stop", "#d97f57")
    ),
    "Tela" to listOf(
        FuncaoPronta("brilho_mais", "Brilho +", "sun", "#d99a45"),
        FuncaoPronta("brilho_menos", "Brilho -", "sun", "#8a7762"),
        FuncaoPronta("captura", "Captura de tela", "tesoura", "#d99a45"),
        FuncaoPronta("ferramenta_captura", "Ferramenta de Captura", "recorte", "#d99a45"),
        FuncaoPronta("game_bar", "Barra de Jogos", "game", "#4da38c"),
        FuncaoPronta("projetar", "Projetar / segunda tela", "cast", "#3f8f7d"),
        FuncaoPronta("lupa", "Lupa", "search", "#3f8f7d"),
        FuncaoPronta("teclado_virtual", "Teclado virtual", "key", "#d99a45")
    ),
    "Janelas" to listOf(
        FuncaoPronta("area_trabalho", "Mostrar área de trabalho", "onda", "#3f8f7d"),
        FuncaoPronta("visao_tarefas", "Visão de tarefas", "layers", "#d99a45"),
        FuncaoPronta("alternar_janela", "Alternar janela", "swap", "#3f8f7d"),
        FuncaoPronta("fechar_janela", "Fechar janela", "x", "#d96f52"),
        FuncaoPronta("minimizar_tudo", "Minimizar tudo", "monitor", "#8a7762"),
        FuncaoPronta("restaurar_janelas", "Restaurar janelas", "monitor", "#4da38c"),
        FuncaoPronta("encaixar_esquerda", "Encaixar à esquerda", "grid", "#3f8f7d"),
        FuncaoPronta("encaixar_direita", "Encaixar à direita", "grid", "#3f8f7d"),
        FuncaoPronta("maximizar", "Maximizar janela", "monitor", "#4da38c"),
        FuncaoPronta("minimizar", "Minimizar janela", "monitor", "#8a7762"),
        FuncaoPronta("novo_desktop", "Nova área de trabalho", "concha", "#d99a45"),
        FuncaoPronta("desktop_anterior", "Área anterior", "prev", "#3f8f7d"),
        FuncaoPronta("desktop_seguinte", "Próxima área", "next", "#3f8f7d")
    ),
    "Arquivos e pastas" to listOf(
        FuncaoPronta("explorador", "Explorador de Arquivos", "folder", "#d99a45"),
        FuncaoPronta("downloads", "Downloads", "download", "#35705f"),
        FuncaoPronta("documentos", "Documentos", "folder", "#d99a45"),
        FuncaoPronta("imagens", "Imagens", "image", "#4da38c"),
        FuncaoPronta("videos", "Vídeos", "video", "#e58a6e"),
        FuncaoPronta("musicas", "Músicas", "music", "#d99a45"),
        FuncaoPronta("pasta_desktop", "Área de Trabalho (pasta)", "desktop", "#3f8f7d"),
        FuncaoPronta("este_computador", "Este Computador", "monitor", "#3f8f7d"),
        FuncaoPronta("lixeira", "Lixeira", "trash", "#8a7762"),
        FuncaoPronta("esvaziar_lixeira", "Esvaziar Lixeira", "trash", "#d96f52", perigo = true)
    ),
    "Sistema e ferramentas" to listOf(
        FuncaoPronta("configuracoes", "Configurações", "gear", "#8a7762"),
        FuncaoPronta("wifi", "Wi-Fi", "wifi", "#35705f"),
        FuncaoPronta("bluetooth", "Bluetooth", "bluetooth", "#3f8f7d"),
        FuncaoPronta("som_config", "Som (configurações)", "volup", "#3f8f7d"),
        FuncaoPronta("tela_config", "Tela (configurações)", "monitor", "#3f8f7d"),
        FuncaoPronta("atualizacoes", "Windows Update", "update", "#4da38c"),
        FuncaoPronta("gerenciador_tarefas", "Gerenciador de Tarefas", "gauge", "#d99a45"),
        FuncaoPronta("painel_controle", "Painel de Controle", "gear", "#d99a45"),
        FuncaoPronta("terminal", "Terminal (PowerShell)", "terminal", "#4da38c"),
        FuncaoPronta("prompt", "Prompt de Comando", "terminal", "#8a7762"),
        FuncaoPronta("calculadora", "Calculadora", "calc", "#d99a45"),
        FuncaoPronta("bloco_notas", "Bloco de Notas", "note", "#a98a63"),
        FuncaoPronta("paint", "Paint", "brush", "#e58a6e"),
        FuncaoPronta("relogio", "Relógio", "clock", "#3f8f7d"),
        FuncaoPronta("emoji", "Emojis", "smile", "#d99a45"),
        FuncaoPronta("area_transferencia", "Área de transferência", "clipboard", "#d99a45")
    ),
    "Energia" to listOf(
        FuncaoPronta("bloquear", "Bloquear PC", "lock", "#d96f52"),
        FuncaoPronta("suspender", "Suspender", "moon", "#d99a45", perigo = true),
        FuncaoPronta("hibernar", "Hibernar", "moon", "#d97f57", perigo = true),
        FuncaoPronta("sair", "Sair da conta", "logout", "#d99a45", perigo = true),
        FuncaoPronta("reiniciar", "Reiniciar", "refresh", "#d99a45", perigo = true),
        FuncaoPronta("desligar", "Desligar", "power", "#d96f52", perigo = true)
    )
)

/** Função pronta pela chave (null se a chave não é do catálogo). */
internal fun funcaoPorChave(chave: String): FuncaoPronta? =
    FUNCOES_CATALOGO.firstNotNullOfOrNull { (_, lista) ->
        lista.firstOrNull { it.chave == chave }
    }

/** Combinações de tecla prontas: nome -> combinação (tipo "tecla"). */
internal val PRESETS_TECLA: List<Pair<String, String>> = listOf(
    "Copiar" to "ctrl+c",
    "Colar" to "ctrl+v",
    "Recortar" to "ctrl+x",
    "Desfazer" to "ctrl+z",
    "Salvar" to "ctrl+s",
    "Buscar" to "ctrl+f",
    "Captura de tela" to "win+shift+s",
    "Área de trabalho" to "win+d",
    "Fechar janela" to "alt+f4",
    "Alternar janela" to "alt+tab"
)

/** Cores das teclas-pedra oferecidas na edição (as mesmas do painel). */
internal val CORES_ATALHO: List<String> = listOf(
    "#3f8f7d", "#7fc4ae", "#e0a458", "#e58a6e",
    "#35705f", "#c85f42", "#bfe0d2", "#a98a63"
)

/** Tamanhos guardados na grade lógica: chave -> rótulo. */
internal val ROTULO_TAMANHO: List<Pair<String, String>> = listOf(
    "1x1" to "Normal",
    "2x1" to "Largo",
    "1x2" to "Alto",
    "2x2" to "Grande"
)

/** Ícones-símbolo que a edição oferece (nomes de ICONES do painel). */
internal val ICONES_ESCOLHA: List<String> = listOf(
    "grid", "star", "onda", "concha", "pedra", "farol", "gota", "bussola",
    "folder", "globe", "play", "music", "game", "code", "terminal",
    "camera", "tesoura", "monitor", "cast", "wifi", "bluetooth", "gear",
    "lock", "power", "key", "sun", "moon", "clock", "calc", "note",
    "brush", "clipboard", "smile", "calendario", "email", "chat", "livro",
    "carteira", "fone", "mic", "image", "video", "download", "trash",
    "search", "layers", "swap", "refresh", "logout", "volup", "mute"
)

/**
 * Funções essenciais do "começar rápido" da grade vazia: só funções
 * prontas (nada destrutivo), para o primeiro uso não ficar na areia
 * limpa sem caminho. Chaves do catálogo acima.
 */
internal val FUNCOES_ESSENCIAIS: List<String> = listOf(
    "volume_menos", "mudo", "volume_mais", "play_pause",
    "captura", "explorador", "documentos", "bloquear"
)
