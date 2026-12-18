package br.omn9.app

import android.graphics.Canvas
import android.util.Log
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Painel nativo do Omn9: home limpa (logo e opções no topo, abas
 * discretas também no topo, grade de teclas-pedra), edição de
 * verdade (adicionar, renomear, tamanho, cor, ícone, mover
 * arrastando ou tocando, abas, desfazer) e configurações.
 *
 * A grade guardada no PC é lógica: 6 colunas, posição livre com
 * buracos, tamanho 1x1/2x1/1x2/2x2 por aba. A exibição reflui
 * pela largura em dp do aparelho (celular 3–4 colunas, tablet 6):
 * em 6 colunas vê-se a posição exata; em menos, os atalhos são
 * empacotados em ordem de leitura preservando tamanho e ordem,
 * sem tocar no guardado — mesma regra do painel do PC. Mover em
 * tela estreita regrava a grade lógica empacotada pela nova ordem.
 */

// ---------- grade: métrica e posições ----------

/** Célula da grade (coluna/linha, 0-based). */
internal data class Celula(val coluna: Int, val linha: Int)

internal data class MetricaGrade(
    val colunas: Int,
    val larguraGradeDp: Float,
    val celulaWDp: Float,
    val celulaHDp: Float,
    val gapDp: Int,
    val margemDp: Int
)

/**
 * Colunas e tamanho de tecla proporcionais à janela em dp:
 * celular 411dp → 4 colunas, tecla ~87dp; celular 360dp → 4
 * colunas, ~75dp; deitado 891x411dp → 6 colunas; tablet 800dp →
 * 6 colunas, ~113dp; tablet deitado para no teto e centra.
 */
internal fun MainActivity.metricaGrade(): MetricaGrade {
    val largura = larguraDp().takeIf { it.isFinite() && it > 0f } ?: 411f
    val altura = alturaDp().takeIf { it.isFinite() && it > 0f } ?: 800f
    val paisagemBaixa = altura < 480f
    val tablet = minOf(largura, altura) >= 600f
    val margem = when {
        largura < 600f -> 16
        largura < 900f -> 24
        else -> 32
    }
    val gap = (largura / 52f).roundToInt().coerceIn(10, 16)
    val alvoTecla = when {
        paisagemBaixa -> 80f
        largura < 600f -> 86f
        tablet -> 108f
        else -> 98f
    }
    val disponivel = largura - 2f * margem
    var colunas = ((disponivel + gap) / (alvoTecla + gap))
        .roundToInt().coerceIn(3, 6)
    // Tecla nunca abaixo de 72dp (toque e nome legíveis): se
    // apertar, cai uma coluna em vez de espremer.
    while (colunas > 3 &&
        (disponivel - (colunas - 1) * gap) / colunas < 72f) {
        colunas--
    }
    val maxTecla = when {
        paisagemBaixa -> 94f
        tablet && altura >= 700f -> 132f
        tablet -> 124f
        largura < 600f -> 104f
        else -> 116f
    }
    val celulaW = minOf(
        (disponivel - (colunas - 1) * gap) / colunas, maxTecla)
    val celulaH = (celulaW * (if (paisagemBaixa) 0.92f else 1.02f))
        .coerceIn(76f, maxTecla)
    return MetricaGrade(
        colunas = colunas,
        larguraGradeDp = colunas * celulaW + (colunas - 1) * gap,
        celulaWDp = celulaW,
        celulaHDp = celulaH,
        gapDp = gap,
        margemDp = margem)
}

/** Dimensões (largura x altura em células) do tamanho guardado. */
internal fun dimsAtalho(atalho: JSONObject): Pair<Int, Int> =
    when (atalho.optString("tamanho", "1x1")) {
        "2x1" -> 2 to 1
        "1x2" -> 1 to 2
        "2x2" -> 2 to 2
        else -> 1 to 1
    }

internal fun MainActivity.atalhosDaPagina(
    paginaId: String = paginaAtualId
): List<JSONObject> {
    val primeira = paginas().optJSONObject(0)?.optString("id")
        ?: "principal"
    val lista = mutableListOf<JSONObject>()
    val todos = atalhos()
    for (i in 0 until todos.length()) {
        val a = todos.optJSONObject(i) ?: continue
        val pagina = a.optString("pagina").ifBlank { primeira }
        if (pagina == paginaId) lista.add(a)
    }
    return lista
}

private fun celulasDe(
    atalho: JSONObject, pos: Celula, tamanho: String? = null
): Set<Celula> {
    val (w, h) = if (tamanho == null) dimsAtalho(atalho)
        else dimsAtalho(JSONObject().put("tamanho", tamanho))
    val celulas = mutableSetOf<Celula>()
    for (dx in 0 until w) for (dy in 0 until h) {
        celulas.add(Celula(pos.coluna + dx, pos.linha + dy))
    }
    return celulas
}

private fun posicaoGuardada(atalho: JSONObject): Celula = Celula(
    // Dado antigo/corrompido fora da grade nao pode criar uma
    // grade gigante (memoria) nem derrubar a abertura.
    atalho.optInt("coluna", 0).coerceIn(0, 5),
    atalho.optInt("linha", 0).coerceIn(0, 120))

/**
 * Posições de exibição da aba: exatas em 6 colunas; empacotadas
 * em ordem de leitura (linha, coluna) em telas mais estreitas.
 */
internal fun MainActivity.posicoesExibicao(
    lista: List<JSONObject>, colunas: Int
): Map<String, Celula> {
    if (colunas >= 6) {
        return lista.associate { it.optString("id") to posicaoGuardada(it) }
    }
    val ocupadas = mutableSetOf<Celula>()
    val posicoes = mutableMapOf<String, Celula>()
    val ordenada = lista.sortedWith(
        compareBy({ posicaoGuardada(it).linha },
            { posicaoGuardada(it).coluna }))
    for (a in ordenada) {
        val (w0, _) = dimsAtalho(a)
        val w = minOf(w0, colunas)
        var lin = 0
        var colocado = false
        while (!colocado) {
            for (col in 0..colunas - w) {
                val celulas = celulasDe(a, Celula(col, lin))
                if (celulas.any { it in ocupadas }) continue
                ocupadas.addAll(celulas)
                posicoes[a.optString("id")] = Celula(col, lin)
                colocado = true
                break
            }
            if (!colocado) lin++
        }
    }
    return posicoes
}

/** Quem ocupa as células de um tamanho numa posição (grade lógica). */
internal fun MainActivity.ocupantesLogico(
    pos: Celula, tamanho: String, excetoId: String?, paginaId: String
): List<JSONObject> {
    val alvo = celulasDe(JSONObject(), pos, tamanho)
    return atalhosDaPagina(paginaId).filter { a ->
        a.optString("id") != excetoId &&
            celulasDe(a, posicaoGuardada(a)).any { it in alvo }
    }
}

/** Primeira célula livre da grade lógica (6 colunas) numa aba. */
internal fun MainActivity.primeiraLivre(
    tamanho: String, excetoId: String? = null,
    paginaId: String = paginaAtualId
): Celula {
    val (w, _) = dimsAtalho(JSONObject().put("tamanho", tamanho))
    var lin = 0
    while (true) {
        for (col in 0..6 - w) {
            val pos = Celula(col, lin)
            if (ocupantesLogico(pos, tamanho, excetoId, paginaId)
                    .isEmpty()) {
                return pos
            }
        }
        lin++
    }
}

/**
 * Reflow ao arrastar (como tela inicial de celular): o arrastado
 * ocupa a célula alvo e quem estava no caminho desliza para a
 * célula livre mais próxima da posição original (desempate em
 * ordem de leitura). Função pura sobre as posições de exibição.
 */
internal fun calcularReflow(
    lista: List<JSONObject>,
    posicoes: Map<String, Celula>,
    idArrastado: String,
    alvo: Celula,
    colunas: Int
): Map<String, Celula>? {
    val arrastado = lista.firstOrNull { it.optString("id") == idArrastado }
        ?: return null
    val (wArrastado, _) = dimsAtalho(arrastado)
    if (alvo.coluna < 0 || alvo.linha < 0 ||
        alvo.coluna > colunas - minOf(wArrastado, colunas)) return null
    val novas = posicoes.toMutableMap()
    novas[idArrastado] = alvo
    val celulasAlvo = celulasDe(arrastado, alvo)
    val deslocados = lista.filter { a ->
        a.optString("id") != idArrastado &&
            celulasDe(a, posicoes[a.optString("id")] ?: Celula(0, 0))
                .any { it in celulasAlvo }
    }.sortedWith(compareBy(
        { (posicoes[it.optString("id")] ?: Celula(0, 0)).linha },
        { (posicoes[it.optString("id")] ?: Celula(0, 0)).coluna }))
    if (deslocados.isEmpty()) return novas
    val idsDeslocados = deslocados.map { it.optString("id") }.toSet()
    val ocupadas = celulasAlvo.toMutableSet()
    for (a in lista) {
        val id = a.optString("id")
        if (id == idArrastado || id in idsDeslocados) continue
        ocupadas.addAll(celulasDe(a, posicoes[id] ?: Celula(0, 0)))
    }
    val fim = lista.maxOfOrNull {
        (posicoes[it.optString("id")] ?: Celula(0, 0)).linha +
            dimsAtalho(it).second
    } ?: 0
    for (a in deslocados) {
        val (w, _) = dimsAtalho(a)
        val origem = posicoes[a.optString("id")] ?: Celula(0, 0)
        var melhor: Celula? = null
        var melhorChave: Triple<Int, Int, Int>? = null
        for (y in 0..fim + deslocados.size + 2) {
            for (x in 0..colunas - minOf(w, colunas)) {
                val candidato = Celula(x, y)
                if (celulasDe(a, candidato).any { it in ocupadas }) {
                    continue
                }
                val chave = Triple(
                    abs(x - origem.coluna) + abs(y - origem.linha), y, x)
                if (melhorChave == null ||
                    chave.first < melhorChave.first ||
                    (chave.first == melhorChave.first &&
                        (chave.second < melhorChave.second ||
                            (chave.second == melhorChave.second &&
                                chave.third < melhorChave.third)))) {
                    melhor = candidato
                    melhorChave = chave
                }
            }
        }
        val escolhido = melhor ?: Celula(0, fim + 1)
        novas[a.optString("id")] = escolhido
        ocupadas.addAll(celulasDe(a, escolhido))
    }
    return novas
}

/**
 * Grava as posições de exibição na grade lógica guardada: em 6
 * colunas é a posição exata; em tela estreita, a ordem de leitura
 * é empacotada nas 6 colunas (mesma regra do painel).
 */
internal fun MainActivity.aplicarPosicoesExibicao(
    lista: List<JSONObject>,
    posicoes: Map<String, Celula>,
    colunas: Int
) {
    if (colunas >= 6) {
        for (a in lista) {
            val pos = posicoes[a.optString("id")] ?: continue
            a.put("coluna", pos.coluna)
            a.put("linha", pos.linha)
        }
        return
    }
    val ordenada = lista.sortedWith(compareBy(
        { (posicoes[it.optString("id")] ?: Celula(0, 0)).linha },
        { (posicoes[it.optString("id")] ?: Celula(0, 0)).coluna }))
    val ocupadas = mutableSetOf<Celula>()
    for (a in ordenada) {
        val (w, _) = dimsAtalho(a)
        var lin = 0
        var colocado = false
        while (!colocado) {
            for (col in 0..6 - w) {
                val pos = Celula(col, lin)
                val celulas = celulasDe(a, pos)
                if (celulas.any { it in ocupadas }) continue
                ocupadas.addAll(celulas)
                a.put("coluna", col)
                a.put("linha", lin)
                colocado = true
                break
            }
            if (!colocado) lin++
        }
    }
}

// ---------- peças pequenas do painel ----------

/** Botão-pílula pequeno do topo (Editar, Concluir, voltar…). */
internal fun MainActivity.botaoPilula(
    rotuloBotao: String,
    primario: Boolean = false,
    aoTocar: () -> Unit
): Button {
    return Button(this).apply {
        text = rotuloBotao
        textSize = 13.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        isAllCaps = false
        minHeight = dp(44)
        minWidth = 0
        elevation = dp(3).toFloat()
        setPadding(dp(16), dp(8), dp(16), dp(8))
        aoRecolorir {
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                if (primario) {
                    setColor(mare.verdeProfundo)
                    setStroke(dp(1), mare.verde)
                } else {
                    setColor(mare.cartaoSuave)
                    setStroke(dp(1), mare.borda)
                }
            }
            setTextColor(if (primario) cor("#FFF8EE") else mare.tinta)
        }
        toque(this)
        setOnClickListener { aoTocar() }
    }
}

/** Pílula de texto clicável (abas, chips de tamanho/tecla…). */
internal fun MainActivity.pilula(
    rotuloPilula: String,
    selecionada: Boolean,
    aoTocar: () -> Unit
): TextView {
    return texto(13.5f,
        { if (selecionada) cor("#FFF8EE") else it.tinta },
        negrito = selecionada).apply {
        text = rotuloPilula
        gravity = Gravity.CENTER
        minHeight = dp(42)
        setPadding(dp(16), dp(9), dp(16), dp(9))
        isClickable = true
        isFocusable = true
        elevation = dp(2).toFloat()
        aoRecolorir {
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                if (selecionada) {
                    setColor(mare.verdeProfundo)
                    setStroke(dp(1), mare.verde)
                } else {
                    setColor(mare.cartao)
                    setStroke(dp(1), mare.borda)
                }
            }
        }
        toque(this)
        setOnClickListener { aoTocar() }
    }
}

/** Círculo de ícone-símbolo (concha) usado em linhas e categorias. */
internal fun MainActivity.circuloIcone(
    nomeIcone: String, corHex: String, ladoDp: Int = 46
): FrameLayout {
    val circulo = FrameLayout(this)
    aoRecolorir {
        val familia = runCatching { cor(corHex) }
            .getOrDefault(mare.verde)
        circulo.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(misturar(familia, mare.cartao, 0.62f))
            setStroke(dp(1), misturar(familia, mare.borda, 0.45f))
        }
    }
    val icone = IconeView(this, nomeIcone) {
        val base = runCatching { cor(corHex) }.getOrDefault(mare.verde)
        if (mare.escuro) misturar(base, Color.WHITE, 0.38f)
        else misturar(base, cor("#2A1206"), 0.28f)
    }
    aoRecolorir { icone.invalidate() }
    val ladoIcone = dp((ladoDp * 0.58f).toInt())
    val params = FrameLayout.LayoutParams(ladoIcone, ladoIcone,
        Gravity.CENTER)
    circulo.addView(icone, params)
    circulo.layoutParams = LinearLayout.LayoutParams(dp(ladoDp), dp(ladoDp))
    return circulo
}

/** Linha de opção de diálogo/configurações: ícone, título, descrição. */
internal fun MainActivity.linhaOpcao(
    nomeIcone: String,
    corHex: String,
    titulo: String,
    descricao: String?,
    aoTocar: () -> Unit
): LinearLayout {
    val linha = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        isClickable = true
        isFocusable = true
        contentDescription = titulo
    }
    pintarSeixo(linha, { it.cartaoSuave }, raio = 22)
    toque(linha)
    linha.addView(circuloIcone(nomeIcone, corHex, 44))
    val textos = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    textos.addView(texto(15.5f, { it.tinta }, negrito = true).apply {
        text = titulo
    })
    if (!descricao.isNullOrBlank()) {
        textos.addView(texto(12.5f, { it.suave }).apply {
            text = descricao
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 2) })
    }
    val paramsTextos = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    paramsTextos.leftMargin = dp(13)
    textos.layoutParams = paramsTextos
    linha.addView(textos)
    val seta = texto(24f, { it.coralTexto }, negrito = true).apply {
        text = "›"
        gravity = Gravity.CENTER
    }
    seta.layoutParams = LinearLayout.LayoutParams(dp(26),
        LinearLayout.LayoutParams.WRAP_CONTENT)
    linha.addView(seta)
    linha.setOnClickListener { aoTocar() }
    return linha
}

// ---------- desenho do painel (tudo no topo) ----------

/**
 * (Re)desenha o painel inteiro a partir do estado: topo fixo com
 * logo/conexão/Editar/Configurações, abas no topo, barra de
 * edição e banner de conexão também no topo — nada sobreposto aos
 * atalhos nem abaixo da grade. Preserva a rolagem (exceto ao
 * trocar de aba) e o modo de edição.
 */
internal fun MainActivity.desenharPainel(voltarAoTopo: Boolean = false) {
    // Desenho blindado: grade/dado inesperado mostra caminho de
    // volta (conexao) em vez de fechar o aplicativo.
    try {
        desenharPainelInterno(voltarAoTopo)
    } catch (t: Throwable) {
        Log.e("Omn9", "Desenhar painel falhou", t)
        tagRecolorirAtual = "fixo"
        runCatching {
            suportePainel.removeAllViews()
            val coluna = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(28), dp(28), dp(28), dp(28))
            }
            coluna.addView(texto(17f, { it.tinta }, negrito = true).apply {
                text = "Nao consegui mostrar a grade agora."
                gravity = Gravity.CENTER
            })
            coluna.addView(botao("Voltar para a conexao", "primario") {
                sairDoPainel()
            }.also { margem(it, 18) })
            suportePainel.addView(coluna, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }
}

private fun MainActivity.desenharPainelInterno(voltarAoTopo: Boolean = false) {
    val rolagemAnterior = if (voltarAoTopo) 0
        else rolagemPainel?.scrollY ?: 0
    limparRecolorir("painel")
    val tagAnterior = tagRecolorirAtual
    tagRecolorirAtual = "painel"

    val coluna = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    coluna.addView(topoPainel())
    if (!mostrandoConfig) {
        abasPainel()?.let { coluna.addView(it) }
        if (modoEdicao && podeEditar) coluna.addView(barraEdicao())
    }
    bannerConexao()?.let { coluna.addView(it) }

    val conteudo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    when {
        mostrandoConfig -> conteudo.addView(telaConfiguracoes())
        cfg == null -> conteudo.addView(estadoCarregando())
        atalhosDaPagina().isEmpty() -> conteudo.addView(estadoVazio())
        else -> conteudo.addView(gradeView())
    }
    val rolagem = ScrollView(this).apply {
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFillViewport = true
        addView(conteudo)
    }
    rolagem.layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
    coluna.addView(rolagem)
    rolagemPainel = rolagem
    if (rolagemAnterior > 0) {
        rolagem.post { rolagem.scrollTo(0, rolagemAnterior) }
    }

    suportePainel.removeAllViews()
    suportePainel.addView(coluna, FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT))
    tagRecolorirAtual = tagAnterior
    atualizarPontoConexao()
}

/** Topo fixo: placa do logo, PC + ponto de conexão, ações. */
private fun MainActivity.topoPainel(): View {
    val metrica = metricaGrade()
    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(metrica.margemDp), dp(14), dp(metrica.margemDp), 0)
    }
    val barra = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
    }
    pintarSeixo(barra, { it.cartao }, raio = 26)

    // Placa clara do logo, compacta.
    val placa = FrameLayout(this)
    placa.background = formaSeixo(18).apply {
        setColor(cor("#FFF3DF"))
        setStroke(dp(1), cor("#E8C39A"))
    }
    placa.setPadding(dp(9), dp(5), dp(9), dp(4))
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.logo_omn9)
        contentDescription = "Omn9"
        adjustViewBounds = true
    }
    logo.layoutParams = FrameLayout.LayoutParams(dp(72), dp(29))
    placa.addView(logo)
    barra.addView(placa)

    val textos = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    val tituloTopo = texto(14.5f, { it.tinta }, negrito = true).apply {
        text = when {
            mostrandoConfig -> "Configurações"
            modoEdicao -> "Editar grade"
            nomePcAtual.isNotBlank() -> nomePcAtual
            else -> "Omn9"
        }
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    textos.addView(tituloTopo)
    val linhaEstado = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val ponto = View(this)
    ponto.layoutParams = LinearLayout.LayoutParams(dp(9), dp(9))
    pontoConexaoPainel = ponto
    linhaEstado.addView(ponto)
    val textoEstado = texto(11.5f, { it.suave }).apply {
        text = when (estadoConexao) {
            "conectado" -> "conectado"
            "reconectando" -> "reconectando…"
            "carregando" -> "conectando…"
            else -> "sem conexão"
        }
        maxLines = 1
    }
    (textoEstado.layoutParams as? LinearLayout.LayoutParams)
        ?: LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).also {
            it.leftMargin = dp(6)
            textoEstado.layoutParams = it
        }
    linhaEstado.addView(textoEstado)
    margem(linhaEstado, 2)
    textos.addView(linhaEstado)
    val paramsTextos = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    paramsTextos.leftMargin = dp(12)
    textos.layoutParams = paramsTextos
    barra.addView(textos)

    when {
        mostrandoConfig -> barra.addView(botaoPilula("← Grade") {
            mostrandoConfig = false
            desenharPainel()
        })
        modoEdicao -> barra.addView(botaoPilula("Concluir",
            primario = true) {
            modoEdicao = false
            selecionadoMoverId = null
            desenharPainel()
        })
        else -> {
            if (podeEditar) {
                barra.addView(botaoPilula("Editar") {
                    modoEdicao = true
                    desenharPainel()
                })
            }
            val engrenagem = FrameLayout(this).apply {
                isClickable = true
                isFocusable = true
                contentDescription = "Configurações"
                elevation = dp(3).toFloat()
            }
            aoRecolorir {
                engrenagem.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(mare.cartaoSuave)
                    setStroke(dp(1), mare.borda)
                }
            }
            val iconeEngrenagem = IconeView(this, "gear") { mare.verde }
            aoRecolorir { iconeEngrenagem.invalidate() }
            engrenagem.addView(iconeEngrenagem,
                FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER))
            val paramsEngrenagem = LinearLayout.LayoutParams(dp(44), dp(44))
            paramsEngrenagem.leftMargin = dp(8)
            engrenagem.layoutParams = paramsEngrenagem
            toque(engrenagem)
            engrenagem.setOnClickListener {
                mostrandoConfig = true
                desenharPainel(voltarAoTopo = true)
            }
            barra.addView(engrenagem)
        }
    }
    externo.addView(barra)
    return externo
}

/** Abas discretas no topo (só quando há mais de uma, ou editando). */
private fun MainActivity.abasPainel(): View? {
    val lista = paginas()
    if (lista.length() <= 1 && !modoEdicao) return null
    val metrica = metricaGrade()
    val fileira = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(metrica.margemDp), dp(12), dp(metrica.margemDp),
            dp(2))
    }
    for (i in 0 until lista.length()) {
        val pg = lista.optJSONObject(i) ?: continue
        val id = pg.optString("id")
        val aba = pilula(pg.optString("nome", "Página"),
            selecionada = id == paginaAtualId) {
            if (id != paginaAtualId) trocarPagina(id)
            else if (modoEdicao) dialogoPaginas()
        }
        aba.contentDescription = "Página ${pg.optString("nome")}"
        if (i > 0) {
            (aba.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
                    .also { aba.layoutParams = it }
            (aba.layoutParams as LinearLayout.LayoutParams)
                .leftMargin = dp(8)
        }
        fileira.addView(aba)
    }
    if (modoEdicao && podeEditar) {
        val nova = pilula("+ Nova aba", selecionada = false) {
            novaPagina()
        }
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        params.leftMargin = dp(8)
        nova.layoutParams = params
        fileira.addView(nova)
    }
    return HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(fileira)
    }
}

/** Barra do modo de edição, no topo: novo, abas, desfazer, dica. */
private fun MainActivity.barraEdicao(): View {
    val metrica = metricaGrade()
    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(metrica.margemDp), dp(12), dp(metrica.margemDp), 0)
    }
    val fileira = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    fileira.addView(botaoPilula("+ Atalho", primario = true) {
        novoAtalho()
    })
    val btnAbas = botaoPilula("Abas") { dialogoPaginas() }
    (btnAbas.layoutParams as? LinearLayout.LayoutParams)
        ?: LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).also {
            btnAbas.layoutParams = it
        }
    (btnAbas.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8)
    fileira.addView(btnAbas)
    val btnDesfazer = botaoPilula("Desfazer") { desfazer() }
    val paramsDesfazer = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT)
    paramsDesfazer.leftMargin = dp(8)
    btnDesfazer.layoutParams = paramsDesfazer
    fileira.addView(btnDesfazer)
    externo.addView(fileira)
    externo.addView(texto(12f, { it.suave }).apply {
        text = if (selecionadoMoverId != null)
            "Toque numa tecla ou num espaço livre para mover o " +
                "atalho selecionado. Toque nele de novo para cancelar."
        else "Toque numa tecla para editar · segure e arraste " +
            "para mover"
        setLineSpacing(0f, 1.25f)
    }.also { margem(it, 9) })
    return externo
}

/** Aviso de conexão no topo (nunca sobreposto à grade). */
private fun MainActivity.bannerConexao(): View? {
    if (estadoConexao == "conectado") return null
    if (cfg == null && estadoConexao == "carregando") return null
    val metrica = metricaGrade()
    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(metrica.margemDp), dp(12), dp(metrica.margemDp), 0)
    }
    val cartao = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(12), dp(12), dp(12))
    }
    pintarSeixo(cartao, { it.cartao }, borda = { it.coral }, raio = 24,
        espessuraBorda = 2)
    val mensagem = texto(13.5f, { it.tinta }, negrito = true).apply {
        text = if (estadoConexao == "reconectando")
            "Procurando seu PC na rede…"
        else "Sem conexão com o PC. Confira se o Omn9 está aberto " +
            "nele e se este aparelho está no mesmo Wi-Fi."
        setLineSpacing(0f, 1.3f)
    }
    mensagem.layoutParams = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    cartao.addView(mensagem)
    val btnReconectar = botaoPilula("Reconectar") {
        estadoConexao = "reconectando"
        desenharPainel()
        carregarPainel()
        reconectarSilencioso()
    }
    val paramsBtn = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT)
    paramsBtn.leftMargin = dp(10)
    btnReconectar.layoutParams = paramsBtn
    cartao.addView(btnReconectar)
    externo.addView(cartao)
    return externo
}

/** Grade ainda carregando (primeira abertura pareada). */
private fun MainActivity.estadoCarregando(): View {
    val metrica = metricaGrade()
    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(metrica.margemDp), dp(36), dp(metrica.margemDp),
            dp(40))
    }
    val cartao = cartaoColuna()
    cartao.gravity = Gravity.CENTER_HORIZONTAL
    cartao.addView(placaLogo(168))
    val progresso = ProgressBar(this).apply {
        isIndeterminate = true
        indeterminateTintList =
            android.content.res.ColorStateList.valueOf(mare.coral)
    }
    progresso.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    margem(progresso, 22)
    cartao.addView(progresso)
    cartao.addView(texto(16f, { it.tinta }, negrito = true).apply {
        text = "Conectando ao seu PC…"
        gravity = Gravity.CENTER
    }.also { margem(it, 16) })
    cartao.addView(texto(13.5f, { it.suave }).apply {
        text = "Buscando sua grade de atalhos na rede local."
        gravity = Gravity.CENTER
        setLineSpacing(0f, 1.3f)
    }.also { margem(it, 8) })
    if (estadoConexao == "sem") {
        val btnTrocar = botao("Trocar de PC", "fantasma") {
            sairDoPainel()
        }
        margem(btnTrocar, 20)
        cartao.addView(btnTrocar)
    }
    externo.addView(cartao)
    return externo
}

/** Aba sem atalhos: areia limpa, com caminho para começar. */
private fun MainActivity.estadoVazio(): View {
    val metrica = metricaGrade()
    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(metrica.margemDp), dp(30), dp(metrica.margemDp),
            dp(40))
    }
    val cartao = cartaoColuna()
    cartao.gravity = Gravity.CENTER_HORIZONTAL
    val onda = IconeView(this, "onda") { mare.verde }
    aoRecolorir { onda.invalidate() }
    onda.layoutParams = LinearLayout.LayoutParams(dp(84), dp(40))
    cartao.addView(onda)
    val primeiroUso = cfg?.optBoolean("primeiroUso", false) ?: false
    cartao.addView(texto(24f, { it.tinta }, serifada = true,
        negrito = true).apply {
        text = if (primeiroUso) "Bem-vindo ao Omn9"
            else "Areia limpa por aqui"
        gravity = Gravity.CENTER
    }.also { margem(it, 14) })
    cartao.addView(texto(14.5f, { it.suave }).apply {
        text = if (primeiroUso)
            "Monte sua grade do seu jeito: programas do PC, sites, " +
                "teclas e funções prontas — tudo a um toque."
        else "Nenhum atalho nesta página ainda."
        gravity = Gravity.CENTER
        setLineSpacing(0f, 1.35f)
    }.also { margem(it, 10) })
    if (podeEditar) {
        val btnNovo = botao("+ Criar meu primeiro atalho", "primario") {
            if (!modoEdicao) modoEdicao = true
            novoAtalho()
        }
        margem(btnNovo, 22)
        cartao.addView(btnNovo)
        val btnEssenciais = botao("Adicionar funções essenciais",
            "secundario") {
            adicionarEssenciais()
        }
        margem(btnEssenciais, 12)
        cartao.addView(btnEssenciais)
        cartao.addView(texto(12.5f, { it.suave }).apply {
            text = "Volume, play/pausar, captura, pastas e bloquear " +
                "o PC — dá para reorganizar e apagar depois."
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }.also { margem(it, 12) })
    } else {
        cartao.addView(texto(13.5f, { it.suave }).apply {
            text = "Este aparelho só pode executar atalhos. Para " +
                "montar a grade, edite no PC ou num aparelho com " +
                "permissão de editar."
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.35f)
        }.also { margem(it, 16) })
    }
    externo.addView(cartao)
    return externo
}

/** Começar rápido: funções essenciais na aba atual. */
internal fun MainActivity.adicionarEssenciais() {
    val backup = copiaCfg() ?: return
    val existentes = atalhosDaPagina()
        .filter { it.optString("tipo") == "funcao" }
        .map { it.optString("alvo") }.toSet()
    var adicionados = 0
    for (chave in FUNCOES_ESSENCIAIS) {
        if (chave in existentes) continue
        val funcao = funcaoPorChave(chave) ?: continue
        val pos = primeiraLivre("1x1")
        atalhos().put(JSONObject()
            .put("id", novoIdAtalho())
            .put("nome", funcao.nome)
            .put("tipo", "funcao")
            .put("alvo", funcao.chave)
            .put("icone", funcao.icone)
            .put("cor", funcao.cor)
            .put("tamanho", "1x1")
            .put("coluna", pos.coluna)
            .put("linha", pos.linha)
            .put("pagina", paginaAtualId))
        adicionados++
    }
    if (adicionados == 0) {
        aviso("As funções essenciais já estão nesta página")
        return
    }
    cfg?.put("primeiroUso", false)
    modoEdicao = false
    salvarCfg(backup) { ok ->
        if (ok) aviso("Grade pronta — toque numa tecla para usar")
    }
}

internal fun novoIdAtalho(): String =
    "a" + System.currentTimeMillis().toString(36) +
        (0..999).random().toString(36)

// ---------- grade de teclas-pedra ----------

/** Fundo da tecla: pedra lisa sobre areia molhada — sombra de
 *  contato, corpo tingido pela cor do atalho, brilho no topo e
 *  cantos assimétricos de seixo. Recolore com a maré. */
internal class PedraDrawable(
    private val act: MainActivity,
    private val corHex: String,
    private val editando: Boolean,
    private val selecionada: Boolean
) : Drawable() {
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        runCatching { desenharPedra(canvas) }
    }

    private fun desenharPedra(canvas: Canvas) {
        val m = act.mare
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val corBase = runCatching { act.cor(corHex) }
            .getOrDefault(m.verde)
        val margemSombra = act.dpF(3f)
        val pedra = RectF(
            b.left + margemSombra, b.top + act.dpF(2f),
            b.right - margemSombra, b.bottom - act.dpF(7f))
        val menor = minOf(pedra.width(), pedra.height())
        fun caminhoPedra(ret: RectF): Path {
            val caminho = Path()
            caminho.addRoundRect(ret, floatArrayOf(
                menor * 0.34f, menor * 0.30f,
                menor * 0.22f, menor * 0.34f,
                menor * 0.36f, menor * 0.24f,
                menor * 0.20f, menor * 0.32f), Path.Direction.CW)
            return caminho
        }
        // Sombra de contato em camadas (sem blur caro).
        pincel.style = Paint.Style.FILL
        pincel.shader = null
        val sombra = if (m.escuro) Color.BLACK else act.cor("#3E2C16")
        for ((deslocamento, alfa) in listOf(6f to 34, 4f to 52, 2f to 64)) {
            pincel.color = act.comAlfa(sombra, alfa)
            val retSombra = RectF(pedra)
            retSombra.offset(0f, act.dpF(deslocamento))
            canvas.drawPath(caminhoPedra(retSombra), pincel)
        }
        // Corpo: cor do atalho dissolvida no cartão da maré.
        val caminho = caminhoPedra(pedra)
        pincel.shader = LinearGradient(
            pedra.left, pedra.top, pedra.right, pedra.bottom,
            intArrayOf(
                act.misturar(corBase, m.cartao, if (m.escuro) 0.80f else 0.76f),
                act.misturar(corBase, m.cartaoSuave, if (m.escuro) 0.66f else 0.58f)),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(caminho, pincel)
        pincel.shader = null
        // Brilho de pedra molhada no canto superior esquerdo.
        canvas.save()
        canvas.clipPath(caminho)
        pincel.color = act.comAlfa(Color.WHITE, if (m.escuro) 24 else 66)
        canvas.drawOval(RectF(
            pedra.left - pedra.width() * 0.25f,
            pedra.top - pedra.height() * 0.45f,
            pedra.left + pedra.width() * 0.75f,
            pedra.top + pedra.height() * 0.35f), pincel)
        // Base levemente mais funda, como pedra assentada na areia.
        pincel.shader = LinearGradient(
            0f, pedra.bottom - pedra.height() * 0.38f,
            0f, pedra.bottom,
            intArrayOf(act.comAlfa(act.cor("#5E4828"), 0),
                act.comAlfa(act.cor("#5E4828"), if (m.escuro) 54 else 34)),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(pedra, pincel)
        pincel.shader = null
        canvas.restore()
        // Borda: tracejada editando, coral firme selecionada.
        pincel.style = Paint.Style.STROKE
        when {
            selecionada -> {
                pincel.color = m.coral
                pincel.strokeWidth = act.dpF(2.6f)
                pincel.pathEffect = null
            }
            editando -> {
                pincel.color = act.comAlfa(m.coral, 190)
                pincel.strokeWidth = act.dpF(1.8f)
                pincel.pathEffect = DashPathEffect(
                    floatArrayOf(act.dpF(6f), act.dpF(5f)), 0f)
            }
            else -> {
                pincel.color = act.misturar(corBase, m.borda, 0.35f)
                pincel.strokeWidth = act.dpF(1.4f)
                pincel.pathEffect = null
            }
        }
        canvas.drawPath(caminho, pincel)
        pincel.pathEffect = null
    }

    override fun setAlpha(alpha: Int) { pincel.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        pincel.colorFilter = colorFilter
    }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Uma tecla-pedra: concha com o ícone (símbolo desenhado, imagem
 * real do PC com cache, ou a inicial do nome) e o nome legível.
 * A família de cor da concha gira vidro do mar → âmbar → coral,
 * como no painel.
 */
internal class TeclaView(
    private val act: MainActivity,
    val atalho: JSONObject,
    indice: Int,
    celulaWDp: Float,
    editando: Boolean,
    selecionada: Boolean
) : FrameLayout(act) {

    init {
        isClickable = true
        isFocusable = true
        contentDescription = if (editando)
            "Atalho ${atalho.optString("nome")}. Toque para editar, " +
                "segure e arraste para mover"
        else "Executar ${atalho.optString("nome")} no PC"
        val corHex = atalho.optString("cor", "#3f8f7d")
        background = PedraDrawable(act, corHex, editando, selecionada)
        act.aoRecolorir { background?.invalidateSelf() }

        val (spanW, spanH) = dimsAtalho(atalho)
        val coluna = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(act.dp(7), act.dp(6), act.dp(7), act.dp(10))
        }
        // Concha do ícone.
        val ladoConcha = (celulaWDp * 0.52f).coerceIn(38f, 60f) *
            if (spanW * spanH >= 4) 1.28f else 1f
        val concha = FrameLayout(act)
        val familiasClaras = listOf("#7fc4ae", "#e0a458", "#e58a6e")
        val familiasEscuras = listOf("#35705f", "#8a5a1d", "#9c4a32")
        act.aoRecolorir {
            val familia = act.cor(
                (if (act.mare.escuro) familiasEscuras else familiasClaras)
                    [indice % 3])
            concha.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(act.misturar(familia, act.mare.cartao, 0.58f))
                setStroke(act.dp(1),
                    act.misturar(familia, act.mare.borda, 0.4f))
            }
        }
        val iconeNome = atalho.optString("icone", "grid")
        if (iconeNome.startsWith("img:")) {
            // Imagem real do PC (programa ou enviada): cache de
            // memória/disco; enquanto não vem (ou se falhar), a
            // inicial do nome mora na concha — nunca emoji.
            val letra = act.texto(ladoConcha * 0.42f, { it.verde },
                serifada = true, negrito = true).apply {
                text = atalho.optString("nome").trim()
                    .firstOrNull()?.uppercase() ?: "9"
                gravity = Gravity.CENTER
            }
            concha.addView(letra, LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.CENTER))
            val imagem = ImageView(act).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                alpha = 0f
                contentDescription = null
            }
            val ladoImagem = act.dp((ladoConcha * 0.78f).toInt())
            concha.addView(imagem, LayoutParams(
                ladoImagem, ladoImagem, Gravity.CENTER))
            val relativo = iconeNome.removePrefix("img:")
            val chave = (act.enderecoAtual ?: "") + "/icons/" + relativo
            val emMemoria = CacheIcones.emMemoria(chave)
            if (emMemoria != null) {
                imagem.setImageBitmap(emMemoria)
                imagem.alpha = 1f
                letra.visibility = View.GONE
            } else {
                CacheIcones.obter(
                    chave = chave,
                    baixar = {
                        act.requisicaoBytes("/icons/" + relativo
                            .split("/").joinToString("/") { Uri.encode(it) })
                    },
                    postar = { acao -> act.handler.post { acao() } }
                ) { bitmap ->
                    if (bitmap != null && parent != null) {
                        imagem.setImageBitmap(bitmap)
                        imagem.animate().alpha(1f).setDuration(240).start()
                        letra.visibility = View.GONE
                    }
                }
            }
        } else {
            val icone = IconeView(act, iconeNome) {
                val base = runCatching { act.cor(corHex) }
                    .getOrDefault(act.mare.verde)
                if (act.mare.escuro) act.misturar(base, Color.WHITE, 0.38f)
                else act.misturar(base, act.cor("#2A1206"), 0.28f)
            }
            act.aoRecolorir { icone.invalidate() }
            val ladoIcone = act.dp((ladoConcha * 0.62f).toInt())
            concha.addView(icone, LayoutParams(
                ladoIcone, ladoIcone, Gravity.CENTER))
        }
        concha.layoutParams = LinearLayout.LayoutParams(
            act.dp(ladoConcha.toInt()), act.dp(ladoConcha.toInt()))
        coluna.addView(concha)
        val nome = act.texto(
            if (spanW * spanH >= 4) 15f else 13f,
            { it.tinta }, negrito = true).apply {
            text = atalho.optString("nome")
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 0.98f)
        }
        act.margem(nome, 7)
        coluna.addView(nome)
        addView(coluna, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}

/** Linhas da grade no modo de edição (células livres visíveis). */
private class GradeLinhasView(
    private val act: MainActivity,
    private val metrica: MetricaGrade,
    private val linhas: Int
) : View(act) {
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        runCatching { desenharLinhas(canvas) }
    }

    private fun desenharLinhas(canvas: Canvas) {
        val m = act.mare
        for (lin in 0 until linhas) {
            for (col in 0 until metrica.colunas) {
                val x = act.dpF(col * (metrica.celulaWDp + metrica.gapDp))
                val y = act.dpF(lin * (metrica.celulaHDp + metrica.gapDp))
                val ret = RectF(x, y,
                    x + act.dpF(metrica.celulaWDp),
                    y + act.dpF(metrica.celulaHDp))
                pincel.style = Paint.Style.FILL
                pincel.color = act.comAlfa(m.cartao, 44)
                canvas.drawRoundRect(ret, act.dpF(18f), act.dpF(18f),
                    pincel)
                pincel.style = Paint.Style.STROKE
                pincel.strokeWidth = act.dpF(1f)
                pincel.color = act.comAlfa(m.borda, 110)
                canvas.drawRoundRect(ret, act.dpF(18f), act.dpF(18f),
                    pincel)
            }
        }
    }
}

/**
 * A grade da aba atual: teclas posicionadas pela posição guardada
 * (refluída pela largura), toque executa, segurar abre o menu
 * (ou arrasta, no modo de edição, com reflow ao vivo).
 */
private fun MainActivity.gradeView(): View {
    val metrica = metricaGrade()
    val lista = atalhosDaPagina()
    var posicoes = posicoesExibicao(lista, metrica.colunas)
    // No modo de edição sobra uma linha livre embaixo, para
    // arrastar uma tecla para uma fileira nova.
    val linhas = maxOf(1, lista.maxOfOrNull { a ->
        (posicoes[a.optString("id")] ?: Celula(0, 0)).linha +
            dimsAtalho(a).second
    } ?: 1) + if (modoEdicao) 1 else 0
    val alturaGradeDp = linhas * metrica.celulaHDp +
        (linhas - 1) * metrica.gapDp

    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(metrica.margemDp), dp(16), dp(metrica.margemDp),
            dp(44))
    }
    val grade = FrameLayout(this)
    val paramsGrade = LinearLayout.LayoutParams(
        dp(metrica.larguraGradeDp.toInt()), dp(alturaGradeDp.toInt()))
    paramsGrade.gravity = Gravity.CENTER_HORIZONTAL
    grade.layoutParams = paramsGrade

    if (modoEdicao) {
        val linhasView = GradeLinhasView(this, metrica, linhas)
        aoRecolorir { linhasView.invalidate() }
        grade.addView(linhasView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
    }
    // Destaque da célula alvo durante o arrastar.
    val alvoView = View(this).apply { visibility = View.GONE }
    aoRecolorir {
        alvoView.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(comAlfa(mare.coral, 52))
            setStroke(dp(2), mare.coral)
        }
    }
    grade.addView(alvoView)

    val teclas = mutableMapOf<String, TeclaView>()
    var arrastandoId: String? = null
    var backupArrasto: JSONObject? = null
    var posicoesArrasto: Map<String, Celula>? = null

    fun xCelula(coluna: Int): Float =
        dpF(coluna * (metrica.celulaWDp + metrica.gapDp))
    fun yCelula(linha: Int): Float =
        dpF(linha * (metrica.celulaHDp + metrica.gapDp))

    fun animarPara(tecla: TeclaView, destino: Celula) {
        val base = posicoes[tecla.atalho.optString("id")] ?: Celula(0, 0)
        tecla.animate()
            .translationX(xCelula(destino.coluna) - xCelula(base.coluna))
            .translationY(yCelula(destino.linha) - yCelula(base.linha))
            .setDuration(210)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun moverSelecionadoPara(alvo: Celula) {
        val id = selecionadoMoverId ?: return
        val novas = calcularReflow(lista, posicoes, id, alvo,
            metrica.colunas)
        if (novas == null) {
            aviso("Não cabe aí — escolha outro espaço")
            return
        }
        val backup = copiaCfg()
        aplicarPosicoesExibicao(lista, novas, metrica.colunas)
        selecionadoMoverId = null
        salvarCfg(backup, silencioso = true) { ok ->
            if (ok) aviso("Atalho movido")
        }
    }

    for ((indice, atalho) in lista.withIndex()) {
        val id = atalho.optString("id")
        val pos = posicoes[id] ?: Celula(0, 0)
        val (spanW, spanH) = dimsAtalho(atalho)
        val tecla = TeclaView(this, atalho, indice, metrica.celulaWDp,
            editando = modoEdicao,
            selecionada = id == selecionadoMoverId)
        val larguraTecla = spanW * metrica.celulaWDp +
            (spanW - 1) * metrica.gapDp
        val alturaTecla = spanH * metrica.celulaHDp +
            (spanH - 1) * metrica.gapDp
        val params = FrameLayout.LayoutParams(
            dp(larguraTecla.toInt()), dp(alturaTecla.toInt()))
        params.leftMargin = xCelula(pos.coluna).roundToInt()
        params.topMargin = yCelula(pos.linha).roundToInt()
        tecla.layoutParams = params
        teclas[id] = tecla
        grade.addView(tecla)

        // Balanço leve no modo de edição (tecla "solta" para mover).
        if (modoEdicao && id != selecionadoMoverId) {
            balancarTecla(tecla, indice)
        }

        // Acessibilidade (TalkBack) aciona o clique, nao o toque.
        tecla.setOnClickListener {
            when {
                selecionadoMoverId != null &&
                    selecionadoMoverId != id ->
                    moverSelecionadoPara(pos)
                selecionadoMoverId == id -> {
                    selecionadoMoverId = null
                    desenharPainel()
                }
                modoEdicao -> menuAtalho(atalho)
                else -> executarAtalho(atalho)
            }
        }
        var inicioX = 0f
        var inicioY = 0f
        var menuAberto = false
        var arrastoComecou = false
        var alvoAtual: Celula? = null
        val segurar = Runnable {
            if (modoEdicao && podeEditar) {
                arrastoComecou = true
                arrastandoId = id
                backupArrasto = copiaCfg()
                posicoesArrasto = posicoes
                alvoAtual = pos
                tecla.animate().cancel()
                tecla.rotation = 0f
                tecla.bringToFront()
                tecla.elevation = dp(10).toFloat()
                tecla.animate().scaleX(1.06f).scaleY(1.06f)
                    .setDuration(150).start()
                grade.parent?.requestDisallowInterceptTouchEvent(true)
                vibrar(24)
            } else if (podeEditar) {
                menuAberto = true
                vibrar(20)
                menuAtalho(atalho)
            }
        }
        tecla.setOnTouchListener { vista, evento ->
            when (evento.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    inicioX = evento.rawX
                    inicioY = evento.rawY
                    menuAberto = false
                    arrastoComecou = false
                    if (!modoEdicao) {
                        vista.animate().scaleX(0.955f).scaleY(0.955f)
                            .setDuration(90).start()
                    }
                    handler.postDelayed(segurar,
                        if (modoEdicao) 340 else 520)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = evento.rawX - inicioX
                    val dy = evento.rawY - inicioY
                    if (arrastoComecou && arrastandoId == id) {
                        vista.translationX = dx
                        vista.translationY = dy
                        // Célula alvo pelo centro da tecla arrastada.
                        val centroX = xCelula(pos.coluna) + dx +
                            dpF(larguraTecla) / 2f
                        val centroY = yCelula(pos.linha) + dy +
                            dpF(alturaTecla) / 2f
                        val passoX = dpF(metrica.celulaWDp + metrica.gapDp)
                        val passoY = dpF(metrica.celulaHDp + metrica.gapDp)
                        val colAlvo = (centroX / passoX).toInt()
                            .coerceIn(0, metrica.colunas -
                                minOf(spanW, metrica.colunas))
                        val linAlvo = (centroY / passoY).toInt()
                            .coerceAtLeast(0)
                        val alvo = Celula(colAlvo, linAlvo)
                        if (alvo != alvoAtual) {
                            val novas = calcularReflow(lista, posicoes,
                                id, alvo, metrica.colunas)
                            if (novas != null) {
                                alvoAtual = alvo
                                posicoesArrasto = novas
                                for ((outroId, outraTecla) in teclas) {
                                    if (outroId == id) continue
                                    val destino = novas[outroId]
                                        ?: continue
                                    animarPara(outraTecla, destino)
                                }
                                val paramsAlvo = FrameLayout.LayoutParams(
                                    dp(larguraTecla.toInt()),
                                    dp(alturaTecla.toInt()))
                                paramsAlvo.leftMargin =
                                    xCelula(alvo.coluna).roundToInt()
                                paramsAlvo.topMargin =
                                    yCelula(alvo.linha).roundToInt()
                                alvoView.layoutParams = paramsAlvo
                                alvoView.visibility = View.VISIBLE
                                vibrar(8)
                            }
                        }
                    } else if (abs(dx) > dp(14) || abs(dy) > dp(14)) {
                        // Virou rolagem: segurar não dispara.
                        handler.removeCallbacks(segurar)
                        if (!modoEdicao) {
                            vista.animate().scaleX(1f).scaleY(1f)
                                .setDuration(160).start()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(segurar)
                    grade.parent?.requestDisallowInterceptTouchEvent(false)
                    when {
                        arrastoComecou && arrastandoId == id -> {
                            val novas = posicoesArrasto ?: posicoes
                            val mudou = novas[id] != pos
                            arrastandoId = null
                            alvoView.visibility = View.GONE
                            if (mudou) {
                                val backup = backupArrasto
                                aplicarPosicoesExibicao(lista, novas,
                                    metrica.colunas)
                                posicoes = novas
                                salvarCfg(backup, silencioso = true)
                            } else {
                                desenharPainel()
                            }
                        }
                        menuAberto -> Unit
                        selecionadoMoverId != null -> {
                            if (selecionadoMoverId == id) {
                                selecionadoMoverId = null
                                desenharPainel()
                            } else {
                                moverSelecionadoPara(pos)
                            }
                        }
                        modoEdicao -> menuAtalho(atalho)
                        else -> {
                            vista.animate().scaleX(1f).scaleY(1f)
                                .setDuration(220)
                                .setInterpolator(DecelerateInterpolator())
                                .start()
                            executarAtalho(atalho)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(segurar)
                    grade.parent?.requestDisallowInterceptTouchEvent(false)
                    if (arrastoComecou) {
                        arrastandoId = null
                        alvoView.visibility = View.GONE
                        desenharPainel()
                    } else if (!modoEdicao) {
                        vista.animate().scaleX(1f).scaleY(1f)
                            .setDuration(160).start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // Toque num espaço livre com atalho selecionado: move para lá.
    grade.setOnTouchListener { _, evento ->
        if (evento.actionMasked == MotionEvent.ACTION_UP &&
            selecionadoMoverId != null && modoEdicao) {
            val passoX = dpF(metrica.celulaWDp + metrica.gapDp)
            val passoY = dpF(metrica.celulaHDp + metrica.gapDp)
            val alvo = Celula(
                (evento.x / passoX).toInt()
                    .coerceIn(0, metrica.colunas - 1),
                (evento.y / passoY).toInt().coerceAtLeast(0))
            moverSelecionadoPara(alvo)
            true
        } else false
    }

    externo.addView(grade)
    return externo
}

/** Balanço de edição: a tecla oscila um fio, como solta na areia. */
private fun MainActivity.balancarTecla(tecla: TeclaView, indice: Int) {
    tecla.rotation = -0.7f
    fun oscilar(direcao: Float) {
        if (tecla.parent == null || !modoEdicao) {
            tecla.rotation = 0f
            return
        }
        tecla.animate().rotation(direcao)
            .setDuration(150)
            .setStartDelay((indice % 5) * 28L)
            .withEndAction { oscilar(-direcao) }
            .start()
    }
    tecla.post { oscilar(0.7f) }
}

// ---------- menu do atalho (edição) ----------

internal fun rotuloTipoAtalho(atalho: JSONObject): String =
    when (atalho.optString("tipo")) {
        "programa" -> "Programa do PC"
        "site" -> "Site"
        "tecla" -> "Tecla ${atalho.optString("alvo")}"
        "funcao" -> funcaoPorChave(atalho.optString("alvo"))?.nome
            ?: "Função pronta"
        "volume_mais" -> "Volume +"
        "volume_menos" -> "Volume -"
        "mudo" -> "Mudo"
        "captura" -> "Captura de tela"
        "bloquear" -> "Bloquear PC"
        "pasta" -> "Pasta/arquivo"
        "comando" -> "Comando personalizado"
        else -> "Atalho"
    }

internal fun MainActivity.menuAtalho(atalho: JSONObject) {
    if (!podeEditar) {
        aviso("Este aparelho só pode executar atalhos", longo = true)
        return
    }
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = "EDITAR",
        titulo = atalho.optString("nome"),
        conteudo = {
    val conteudo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    conteudo.addView(texto(13f, { it.suave }).apply {
        text = rotuloTipoAtalho(atalho)
    })
    fun opcao(icone: String, corHex: String, titulo: String,
              descricao: String?, acao: () -> Unit) {
        val linha = linhaOpcao(icone, corHex, titulo, descricao) {
            dialogo.dismiss()
            acao()
        }
        margem(linha, 12)
        conteudo.addView(linha)
    }
    opcao("brush", "#e58a6e", "Editar atalho",
        "Nome, tamanho, cor e ícone") { editarAtalho(atalho) }
    opcao("note", "#a98a63", "Renomear", null) {
        dialogoTexto("Renomear atalho", "Nome do botão",
            atalho.optString("nome"), "Salvar") { nome ->
            val backup = copiaCfg()
            atalho.put("nome", nome)
            salvarCfg(backup)
        }
    }
    opcao("swap", "#3f8f7d", "Mover tocando",
        "Depois toque onde ele deve ficar") {
        modoEdicao = true
        selecionadoMoverId = atalho.optString("id")
        desenharPainel()
        aviso("Toque numa tecla ou num espaço livre para mover")
    }
    // Tamanho direto no menu, como no painel.
    conteudo.addView(texto(12.5f, { it.suave }, negrito = true).apply {
        text = "Tamanho"
    }.also { margem(it, 18) })
    val fileiraTamanhos = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    for ((valor, rotuloTam) in ROTULO_TAMANHO) {
        val chip = pilula(rotuloTam,
            selecionada = atalho.optString("tamanho", "1x1") == valor) {
            dialogo.dismiss()
            mudarTamanhoAtalho(atalho, valor)
        }
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        if (fileiraTamanhos.childCount > 0) params.leftMargin = dp(8)
        chip.layoutParams = params
        fileiraTamanhos.addView(chip)
    }
    margem(fileiraTamanhos, 9)
    conteudo.addView(fileiraTamanhos)
    // Mover para outra aba.
    val listaPaginas = paginas()
    if (listaPaginas.length() > 1) {
        conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
            .apply { text = "Mover para a página" }
            .also { margem(it, 18) })
        for (i in 0 until listaPaginas.length()) {
            val pg = listaPaginas.optJSONObject(i) ?: continue
            if (pg.optString("id") == paginaAtualId) continue
            opcao("layers", "#d99a45", pg.optString("nome", "Página"),
                null) {
                moverAtalhoParaPagina(atalho, pg.optString("id"),
                    pg.optString("nome", "Página"))
            }
        }
    }
    opcao("trash", "#d96f52", "Apagar atalho",
        "Dá para desfazer depois") {
        dialogoConfirmar("Apagar atalho",
            "Apagar \"${atalho.optString("nome")}\" da sua grade?",
            "Apagar", perigo = true) {
            val backup = copiaCfg()
            val todos = atalhos()
            var indice = -1
            for (i in 0 until todos.length()) {
                if (todos.optJSONObject(i)?.optString("id") ==
                    atalho.optString("id")) {
                    indice = i
                    break
                }
            }
            if (indice >= 0) {
                cfg?.put("atalhos", removerDoArray(todos, indice))
                if (selecionadoMoverId == atalho.optString("id")) {
                    selecionadoMoverId = null
                }
                salvarCfg(backup)
            }
        }
    }
    conteudo
        },
        textoNegativo = "Fechar")
}

internal fun MainActivity.mudarTamanhoAtalho(
    atalho: JSONObject, tamanho: String
) {
    if (atalho.optString("tamanho", "1x1") == tamanho) return
    val backup = copiaCfg()
    atalho.put("tamanho", tamanho)
    val (w, _) = dimsAtalho(atalho)
    val pos = posicaoGuardada(atalho)
    if (pos.coluna > 6 - w ||
        ocupantesLogico(pos, tamanho, atalho.optString("id"),
            paginaAtualId).isNotEmpty()) {
        val livre = primeiraLivre(tamanho, atalho.optString("id"))
        atalho.put("coluna", livre.coluna)
        atalho.put("linha", livre.linha)
    }
    salvarCfg(backup, silencioso = true)
}

internal fun MainActivity.moverAtalhoParaPagina(
    atalho: JSONObject, destinoId: String, destinoNome: String
) {
    val backup = copiaCfg()
    val livre = primeiraLivre(
        atalho.optString("tamanho", "1x1"), atalho.optString("id"),
        destinoId)
    atalho.put("pagina", destinoId)
    atalho.put("coluna", livre.coluna)
    atalho.put("linha", livre.linha)
    salvarCfg(backup, silencioso = true) { ok ->
        if (ok) aviso("Atalho movido para $destinoNome")
    }
}

// ---------- fluxo de criar/editar atalho ----------

/** Dados do atalho sendo criado/editado nos passos do diálogo. */
internal data class FluxoAtalho(
    var nome: String = "",
    var tipo: String = "programa",
    var alvo: String = "",
    var icone: String = "grid",
    var cor: String = "#3f8f7d",
    var tamanho: String = "1x1",
    val editandoId: String? = null
)

/** Executa [bloco] registrando pinturas sob uma etiqueta própria. */
private fun MainActivity.comTagRecolorir(tag: String, bloco: () -> Unit) {
    val anterior = tagRecolorirAtual
    tagRecolorirAtual = tag
    bloco()
    tagRecolorirAtual = anterior
}

internal fun MainActivity.novoAtalho() {
    if (!podeEditar) {
        aviso("Este aparelho só pode executar atalhos", longo = true)
        return
    }
    dialogoTipo(FluxoAtalho())
}

internal fun MainActivity.editarAtalho(atalho: JSONObject) {
    val tipo = atalho.optString("tipo", "programa")
    val legado = tipo in setOf(
        "volume_mais", "volume_menos", "mudo", "captura", "bloquear")
    val fluxo = FluxoAtalho(
        nome = atalho.optString("nome"),
        tipo = if (legado) "funcao" else tipo,
        alvo = if (legado) tipo else atalho.optString("alvo"),
        icone = atalho.optString("icone", "grid"),
        cor = atalho.optString("cor", "#3f8f7d"),
        tamanho = atalho.optString("tamanho", "1x1"),
        editandoId = atalho.optString("id"))
    when (fluxo.tipo) {
        "site" -> dialogoSite(fluxo)
        "tecla" -> dialogoTecla(fluxo)
        "funcao" -> dialogoFuncao(fluxo)
        else -> dialogoPrograma(fluxo)
    }
}

private fun MainActivity.dialogoTipo(fluxo: FluxoAtalho) {
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = if (fluxo.editandoId == null) "NOVO ATALHO"
            else "EDITAR ATALHO",
        titulo = "O que este botão faz?",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val categorias = listOf(
                arrayOf("grid", "#3f8f7d", "Programa do PC",
                    "Já instalado no computador, com ícone real"),
                arrayOf("globe", "#35705f", "Site",
                    "Endereço da internet"),
                arrayOf("key", "#d99a45", "Tecla",
                    "Copiar, colar, captura…"),
                arrayOf("star", "#d99a45", "Função pronta",
                    "Som, tela, janelas, energia…"))
            for ((i, categoria) in categorias.withIndex()) {
                val linha = linhaOpcao(categoria[0], categoria[1],
                    categoria[2], categoria[3]) {
                    dialogo.dismiss()
                    when (i) {
                        0 -> dialogoPrograma(fluxo)
                        1 -> dialogoSite(fluxo)
                        2 -> dialogoTecla(fluxo)
                        else -> dialogoFuncao(fluxo)
                    }
                }
                margem(linha, if (i == 0) 0 else 12)
                conteudo.addView(linha)
            }
            conteudo
        },
        textoNegativo = "Cancelar")
}

// Programas detectados no PC (cache da sessão, por endereço).
private var programasCache: JSONArray? = null
private var programasCacheEndereco: String? = null
private var programasAviso: String = ""

private fun semAcento(texto: String): String =
    java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase()

private fun MainActivity.dialogoPrograma(fluxo: FluxoAtalho) {
    lateinit var dialogo: android.app.AlertDialog
    lateinit var listaContainer: LinearLayout
    lateinit var estadoLista: TextView
    fun listar(filtro: String) {
        limparRecolorir("dialogo-lista")
        listaContainer.removeAllViews()
        val programas = programasCache
        if (programas == null) {
            estadoLista.text = "Procurando programas no PC…"
            estadoLista.visibility = View.VISIBLE
            return
        }
        val busca = semAcento(filtro.trim())
        val achados = mutableListOf<JSONObject>()
        for (i in 0 until programas.length()) {
            val p = programas.optJSONObject(i) ?: continue
            if (busca.isEmpty() ||
                semAcento(p.optString("nome")).contains(busca)) {
                achados.add(p)
            }
        }
        estadoLista.text = when {
            achados.isEmpty() ->
                "Nenhum programa com esse nome. Use o comando " +
                    "manual abaixo."
            programasAviso.isNotBlank() -> programasAviso
            achados.size > 80 ->
                "${achados.size} programas — mostrando 80, refine " +
                    "a busca."
            else -> "${achados.size} programas neste PC"
        }
        estadoLista.visibility = View.VISIBLE
        comTagRecolorir("dialogo-lista") {
            for (p in achados.take(80)) {
                val linha = linhaPrograma(p) {
                    dialogo.dismiss()
                    fluxo.nome = p.optString("nome")
                    fluxo.tipo = "programa"
                    fluxo.alvo = p.optString("comando")
                    fluxo.icone = "img:programas/v2/" +
                        p.optString("id") + ".png"
                    // Garante o ícone real extraído/cacheado no PC
                    // antes de salvar (mesmo cuidado do painel).
                    val idPrograma = p.optString("id")
                    thread {
                        requisicaoBytes(
                            "/api/programas/icone?id=" +
                                Uri.encode(idPrograma))
                    }
                    dialogoPrevia(fluxo)
                }
                margem(linha, 10)
                listaContainer.addView(linha)
            }
        }
    }
    dialogo = dialogoFolha(
        rotuloDialogo = "PROGRAMA DO PC",
        titulo = "Escolha o programa",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val busca = campo("Buscar programa — ex.: Chrome, Word",
                false, uri = false)
            conteudo.addView(busca)
            estadoLista = texto(12.5f, { it.suave }).apply {
                setLineSpacing(0f, 1.3f)
            }
            margem(estadoLista, 12)
            conteudo.addView(estadoLista)
            listaContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            conteudo.addView(listaContainer)
            busca.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    listar(s?.toString() ?: "")
                }
                override fun beforeTextChanged(
                    s: CharSequence?, start: Int, count: Int, after: Int
                ) = Unit
                override fun onTextChanged(
                    s: CharSequence?, start: Int, before: Int, count: Int
                ) = Unit
            })
            // Comando manual: também é onde pasta/comando antigos
            // são editados sem mudar de tipo.
            conteudo.addView(rotulo("OU DIGITE O COMANDO")
                .also { margem(it, 26) })
            val campoNome = campo("Nome do botão", false, uri = false,
                capitalizar = true)
            campoNome.setText(fluxo.nome)
            margem(campoNome, 10)
            conteudo.addView(campoNome)
            val campoComando = campo("Comando ou caminho — ex.: code",
                false, uri = false)
            if (fluxo.tipo in setOf("programa", "pasta", "comando")) {
                campoComando.setText(fluxo.alvo)
            }
            margem(campoComando, 10)
            conteudo.addView(campoComando)
            val erro = texto(13f, { it.coralTexto }, negrito = true)
            margem(erro, 8)
            conteudo.addView(erro)
            val btnContinuar = botao("Continuar", "primario") {
                val nome = campoNome.text.toString().trim()
                val comando = campoComando.text.toString().trim()
                if (nome.isBlank() || comando.isBlank()) {
                    erro.text = "Preencha o nome e o comando para " +
                        "continuar."
                } else {
                    dialogo.dismiss()
                    fluxo.nome = nome
                    // Pasta/comando antigos mantêm o tipo; o resto
                    // vira programa.
                    if (fluxo.tipo !in setOf("pasta", "comando")) {
                        fluxo.tipo = "programa"
                    }
                    fluxo.alvo = comando
                    if (fluxo.icone.startsWith("img:programas/")) {
                        fluxo.icone = "grid"
                    }
                    dialogoPrevia(fluxo)
                }
            }
            margem(btnContinuar, 14)
            conteudo.addView(btnContinuar)
            conteudo
        },
        textoNegativo = "Voltar",
        aoNegativo = { dialogoTipo(fluxo) })
    listar("")
    if (programasCache == null ||
        programasCacheEndereco != enderecoAtual) {
        val geracao = geracaoPainel
        thread {
            val resposta = requisicao("GET", "/api/programas",
                timeoutMs = 30000)
            runOnUiThread {
                if (geracao != geracaoPainel) return@runOnUiThread
                val json = resposta?.json()
                if (resposta != null && resposta.codigo in 200..299 &&
                    json != null) {
                    programasCache = json.optJSONArray("programas")
                        ?: JSONArray()
                    programasCacheEndereco = enderecoAtual
                    programasAviso = json.optString("aviso")
                } else {
                    programasCache = JSONArray()
                    programasCacheEndereco = enderecoAtual
                    programasAviso = "Não consegui ler os programas " +
                        "do PC. Use o comando manual abaixo."
                }
                if (listaContainer.parent != null) listar("")
            }
        }
    }
}

/** Linha de programa detectado, com o ícone real dele. */
private fun MainActivity.linhaPrograma(
    programa: JSONObject, aoTocar: () -> Unit
): LinearLayout {
    val linha = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        isClickable = true
        isFocusable = true
        contentDescription = programa.optString("nome")
    }
    pintarSeixo(linha, { it.cartaoSuave }, raio = 22)
    toque(linha)
    val moldura = FrameLayout(this)
    aoRecolorir {
        moldura.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(misturar(mare.verde, mare.cartao, 0.68f))
            setStroke(dp(1), mare.borda)
        }
    }
    val reserva = IconeView(this, "grid") { mare.verde }
    aoRecolorir { reserva.invalidate() }
    moldura.addView(reserva, FrameLayout.LayoutParams(
        dp(24), dp(24), Gravity.CENTER))
    val imagem = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        alpha = 0f
        contentDescription = null
    }
    moldura.addView(imagem, FrameLayout.LayoutParams(
        dp(34), dp(34), Gravity.CENTER))
    moldura.layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
    linha.addView(moldura)
    val idPrograma = programa.optString("id")
    val chave = (enderecoAtual ?: "") +
        "/api/programas/icone?id=" + idPrograma
    val emMemoria = CacheIcones.emMemoria(chave)
    if (emMemoria != null) {
        imagem.setImageBitmap(emMemoria)
        imagem.alpha = 1f
        reserva.visibility = View.GONE
    } else {
        CacheIcones.obter(
            chave = chave,
            baixar = {
                requisicaoBytes("/api/programas/icone?id=" +
                    Uri.encode(idPrograma))
            },
            postar = { acao -> handler.post { acao() } }
        ) { bitmap ->
            if (bitmap != null && linha.parent != null) {
                imagem.setImageBitmap(bitmap)
                imagem.animate().alpha(1f).setDuration(200).start()
                reserva.visibility = View.GONE
            }
        }
    }
    val textos = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    textos.addView(texto(15f, { it.tinta }, negrito = true).apply {
        text = programa.optString("nome")
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    })
    textos.addView(texto(12f, { it.suave }).apply {
        text = when (programa.optString("categoria")) {
            "windows" -> "Do Windows"
            "store" -> "Microsoft Store"
            else -> "Instalados"
        }
    }.also { margem(it, 2) })
    val paramsTextos = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    paramsTextos.leftMargin = dp(13)
    textos.layoutParams = paramsTextos
    linha.addView(textos)
    linha.setOnClickListener { aoTocar() }
    return linha
}

private fun MainActivity.dialogoSite(fluxo: FluxoAtalho) {
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = "SITE",
        titulo = "Endereço do site",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Endereço (pode ser sem https://)" })
            val campoUrl = campo("Ex.: youtube.com", false)
            if (fluxo.tipo == "site") campoUrl.setText(fluxo.alvo)
            margem(campoUrl, 7)
            conteudo.addView(campoUrl)
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Nome (opcional)" }
                .also { margem(it, 16) })
            val campoNome = campo("Ex.: YouTube", false, uri = false,
                capitalizar = true)
            if (fluxo.tipo == "site") campoNome.setText(fluxo.nome)
            margem(campoNome, 7)
            conteudo.addView(campoNome)
            val erro = texto(13f, { it.coralTexto }, negrito = true)
            margem(erro, 10)
            conteudo.addView(erro)
            val btnContinuar = botao("Continuar", "primario") {
                var url = campoUrl.text.toString().trim()
                if (url.isBlank()) {
                    erro.text = "Digite o endereço do site."
                    return@botao
                }
                if (!url.startsWith("http://", true) &&
                    !url.startsWith("https://", true)) {
                    url = "https://$url"
                }
                val host = runCatching { Uri.parse(url).host }
                    .getOrNull() ?: ""
                if (host.isBlank() || !host.contains(".")) {
                    erro.text = "Esse endereço não parece um site. " +
                        "Confira e tente de novo."
                    return@botao
                }
                dialogo.dismiss()
                fluxo.nome = campoNome.text.toString().trim()
                    .ifBlank { host.removePrefix("www.") }
                fluxo.tipo = "site"
                fluxo.alvo = url
                if (!fluxo.icone.startsWith("img:")) fluxo.icone = "globe"
                dialogoPrevia(fluxo)
            }
            margem(btnContinuar, 16)
            conteudo.addView(btnContinuar)
            conteudo
        },
        textoNegativo = "Voltar",
        aoNegativo = { dialogoTipo(fluxo) })
}

private fun MainActivity.dialogoTecla(fluxo: FluxoAtalho) {
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = "TECLA",
        titulo = "Tecla ou combinação",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            lateinit var campoNome: android.widget.EditText
            lateinit var campoCombo: android.widget.EditText
            lateinit var chipsContainer: LinearLayout
            fun desenharChips() {
                limparRecolorir("dialogo-lista")
                chipsContainer.removeAllViews()
                comTagRecolorir("dialogo-lista") {
                    var fileira: LinearLayout? = null
                    for ((i, preset) in PRESETS_TECLA.withIndex()) {
                        if (i % 2 == 0) {
                            fileira = LinearLayout(this@dialogoTecla)
                                .apply {
                                    orientation =
                                        LinearLayout.HORIZONTAL
                                }
                            margem(fileira, if (i == 0) 0 else 9)
                            chipsContainer.addView(fileira)
                        }
                        val chip = pilula(
                            "${preset.first} · ${preset.second}",
                            selecionada = fluxo.tipo == "tecla" &&
                                fluxo.alvo == preset.second) {
                            fluxo.tipo = "tecla"
                            fluxo.alvo = preset.second
                            fluxo.icone = "key"
                            campoCombo.setText(preset.second)
                            if (campoNome.text.toString().isBlank()) {
                                campoNome.setText(preset.first)
                            }
                            desenharChips()
                        }
                        val params = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        if (i % 2 == 1) params.leftMargin = dp(9)
                        chip.layoutParams = params
                        fileira?.addView(chip)
                    }
                }
            }
            chipsContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            conteudo.addView(chipsContainer)
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Ou digite a combinação" }
                .also { margem(it, 20) })
            campoCombo = campo("Ex.: ctrl+shift+t", false, uri = false)
            if (fluxo.tipo == "tecla") campoCombo.setText(fluxo.alvo)
            margem(campoCombo, 7)
            conteudo.addView(campoCombo)
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Nome do botão" }
                .also { margem(it, 16) })
            campoNome = campo("Ex.: Copiar", false, uri = false,
                capitalizar = true)
            if (fluxo.tipo == "tecla") campoNome.setText(fluxo.nome)
            margem(campoNome, 7)
            conteudo.addView(campoNome)
            val erro = texto(13f, { it.coralTexto }, negrito = true)
            margem(erro, 10)
            conteudo.addView(erro)
            val btnContinuar = botao("Continuar", "primario") {
                val combo = campoCombo.text.toString().trim()
                    .lowercase().replace(" ", "")
                if (combo.isBlank()) {
                    erro.text = "Escolha uma combinação pronta ou " +
                        "digite uma."
                    return@botao
                }
                dialogo.dismiss()
                fluxo.tipo = "tecla"
                fluxo.alvo = combo
                fluxo.icone = "key"
                fluxo.nome = campoNome.text.toString().trim()
                    .ifBlank { combo }
                dialogoPrevia(fluxo)
            }
            margem(btnContinuar, 16)
            conteudo.addView(btnContinuar)
            desenharChips()
            conteudo
        },
        textoNegativo = "Voltar",
        aoNegativo = { dialogoTipo(fluxo) })
}

private fun MainActivity.dialogoFuncao(fluxo: FluxoAtalho) {
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = "FUNÇÃO PRONTA",
        titulo = "Escolha a função",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val atual = if (fluxo.tipo == "funcao") fluxo.alvo else ""
            for ((grupo, funcoes) in FUNCOES_CATALOGO) {
                conteudo.addView(rotulo(grupo.uppercase())
                    .also { margem(it, 20) })
                var fileira: LinearLayout? = null
                for ((i, funcao) in funcoes.withIndex()) {
                    if (i % 2 == 0) {
                        fileira = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                        margem(fileira, 10)
                        conteudo.addView(fileira)
                    }
                    val cartao = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(11), dp(10), dp(11), dp(10))
                        isClickable = true
                        isFocusable = true
                        contentDescription = funcao.nome
                    }
                    pintarSeixo(cartao, { it.cartaoSuave },
                        borda = { m ->
                            if (funcao.chave == atual) m.verde
                            else m.borda
                        }, raio = 20,
                        espessuraBorda = if (funcao.chave == atual) 2
                            else 1)
                    toque(cartao)
                    cartao.addView(circuloIcone(funcao.icone,
                        funcao.cor, 38))
                    val textos = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    textos.addView(texto(13.5f, { it.tinta },
                        negrito = true).apply {
                        text = funcao.nome
                        setLineSpacing(0f, 1.1f)
                    })
                    if (funcao.perigo) {
                        textos.addView(texto(11f,
                            { it.coralTexto }).apply {
                            text = "Pede confirmação"
                        }.also { margem(it, 2) })
                    }
                    val paramsTextos = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    paramsTextos.leftMargin = dp(10)
                    textos.layoutParams = paramsTextos
                    cartao.addView(textos)
                    cartao.setOnClickListener {
                        dialogo.dismiss()
                        fluxo.nome = funcao.nome
                        fluxo.tipo = "funcao"
                        fluxo.alvo = funcao.chave
                        fluxo.icone = funcao.icone
                        fluxo.cor = funcao.cor
                        dialogoPrevia(fluxo)
                    }
                    val params = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    if (i % 2 == 1) params.leftMargin = dp(10)
                    cartao.layoutParams = params
                    fileira?.addView(cartao)
                }
            }
            conteudo
        },
        textoNegativo = "Voltar",
        aoNegativo = { dialogoTipo(fluxo) })
}

/** Prévia da tecla + nome, tamanho, cor e ícone; grava no PC. */
private fun MainActivity.dialogoPrevia(fluxo: FluxoAtalho) {
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = "COMO VAI FICAR",
        titulo = if (fluxo.editandoId == null) "Novo atalho"
            else "Editar atalho",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            // Prévia da pedra (reconstruída a cada ajuste).
            val previaContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            fun desenharPrevia() {
                limparRecolorir("dialogo-previa")
                previaContainer.removeAllViews()
                comTagRecolorir("dialogo-previa") {
                    val falso = JSONObject()
                        .put("id", "previa")
                        .put("nome", fluxo.nome.ifBlank { "Atalho" })
                        .put("tipo", fluxo.tipo)
                        .put("alvo", fluxo.alvo)
                        .put("icone", fluxo.icone)
                        .put("cor", fluxo.cor)
                        .put("tamanho", fluxo.tamanho)
                    val (spanW, spanH) = dimsAtalho(falso)
                    val celula = 96f
                    val tecla = TeclaView(this@dialogoPrevia, falso, 0,
                        celula, editando = false, selecionada = false)
                    tecla.layoutParams = LinearLayout.LayoutParams(
                        dp((spanW * celula + (spanW - 1) * 12).toInt()),
                        dp((spanH * celula + (spanH - 1) * 12).toInt()))
                    previaContainer.addView(tecla)
                }
            }
            conteudo.addView(previaContainer)
            val funcao = if (fluxo.tipo == "funcao")
                funcaoPorChave(fluxo.alvo) else null
            if (funcao != null && funcao.perigo) {
                conteudo.addView(texto(13f, { it.coralTexto },
                    negrito = true).apply {
                    text = "Pede confirmação ao tocar."
                    gravity = Gravity.CENTER
                }.also { margem(it, 12) })
            }
            // Nome.
            val campoNome = campo("Nome do botão", false, uri = false,
                capitalizar = true)
            campoNome.setText(fluxo.nome)
            campoNome.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    fluxo.nome = s?.toString() ?: ""
                    desenharPrevia()
                }
                override fun beforeTextChanged(
                    s: CharSequence?, start: Int, count: Int, after: Int
                ) = Unit
                override fun onTextChanged(
                    s: CharSequence?, start: Int, before: Int, count: Int
                ) = Unit
            })
            margem(campoNome, 18)
            conteudo.addView(campoNome)
            // Tamanho.
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Tamanho" }
                .also { margem(it, 18) })
            val tamanhosContainer = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            fun desenharTamanhos() {
                limparRecolorir("dialogo-tamanhos")
                tamanhosContainer.removeAllViews()
                comTagRecolorir("dialogo-tamanhos") {
                    for ((valor, rotuloTam) in ROTULO_TAMANHO) {
                        val chip = pilula(rotuloTam,
                            selecionada = fluxo.tamanho == valor) {
                            fluxo.tamanho = valor
                            desenharTamanhos()
                            desenharPrevia()
                        }
                        val params = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT)
                        if (tamanhosContainer.childCount > 0) {
                            params.leftMargin = dp(8)
                        }
                        chip.layoutParams = params
                        tamanhosContainer.addView(chip)
                    }
                }
            }
            margem(tamanhosContainer, 9)
            conteudo.addView(tamanhosContainer)
            // Cor.
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Cor da pedra" }
                .also { margem(it, 18) })
            val coresContainer = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            fun desenharCores() {
                limparRecolorir("dialogo-cores")
                coresContainer.removeAllViews()
                comTagRecolorir("dialogo-cores") {
                    for (corHex in CORES_ATALHO) {
                        val amostra = View(this@dialogoPrevia).apply {
                            isClickable = true
                            isFocusable = true
                            contentDescription = "Cor $corHex"
                            elevation = dp(2).toFloat()
                        }
                        aoRecolorir {
                            amostra.background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(cor(corHex))
                                setStroke(
                                    dp(if (fluxo.cor == corHex) 3 else 1),
                                    if (fluxo.cor == corHex) mare.coral
                                    else mare.borda)
                            }
                        }
                        toque(amostra)
                        amostra.setOnClickListener {
                            fluxo.cor = corHex
                            desenharCores()
                            desenharPrevia()
                        }
                        val params = LinearLayout.LayoutParams(
                            dp(40), dp(40))
                        if (coresContainer.childCount > 0) {
                            params.leftMargin = dp(9)
                        }
                        amostra.layoutParams = params
                        coresContainer.addView(amostra)
                    }
                }
            }
            margem(coresContainer, 9)
            conteudo.addView(coresContainer)
            // Ícone.
            conteudo.addView(texto(12.5f, { it.suave }, negrito = true)
                .apply { text = "Ícone" }
                .also { margem(it, 18) })
            if (fluxo.icone.startsWith("img:")) {
                conteudo.addView(texto(13f, { it.suave }).apply {
                    text = "Ícone real vindo do PC."
                }.also { margem(it, 8) })
                val btnSimbolo = botao("Trocar por um símbolo",
                    "fantasma") {
                    fluxo.icone = "grid"
                    dialogo.dismiss()
                    dialogoPrevia(fluxo)
                }
                margem(btnSimbolo, 10)
                conteudo.addView(btnSimbolo)
            } else {
                val iconesContainer = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                fun desenharIcones() {
                    limparRecolorir("dialogo-icones")
                    iconesContainer.removeAllViews()
                    comTagRecolorir("dialogo-icones") {
                        var fileira: LinearLayout? = null
                        for ((i, nomeIcone) in
                            ICONES_ESCOLHA.withIndex()) {
                            if (i % 6 == 0) {
                                fileira = LinearLayout(
                                    this@dialogoPrevia).apply {
                                    orientation =
                                        LinearLayout.HORIZONTAL
                                }
                                margem(fileira, if (i == 0) 0 else 9)
                                iconesContainer.addView(fileira)
                            }
                            val caixa = FrameLayout(this@dialogoPrevia)
                                .apply {
                                    isClickable = true
                                    isFocusable = true
                                    contentDescription =
                                        "Ícone $nomeIcone"
                                }
                            aoRecolorir {
                                caixa.background =
                                    GradientDrawable().apply {
                                        cornerRadius = dp(14).toFloat()
                                        setColor(
                                            if (fluxo.icone == nomeIcone)
                                                misturar(mare.verde,
                                                    mare.cartao, 0.72f)
                                            else mare.cartaoSuave)
                                        setStroke(dp(
                                            if (fluxo.icone == nomeIcone)
                                                2 else 1),
                                            if (fluxo.icone == nomeIcone)
                                                mare.verde
                                            else mare.borda)
                                    }
                            }
                            val icone = IconeView(this@dialogoPrevia,
                                nomeIcone) { mare.verde }
                            aoRecolorir { icone.invalidate() }
                            caixa.addView(icone, FrameLayout.LayoutParams(
                                dp(26), dp(26), Gravity.CENTER))
                            toque(caixa)
                            caixa.setOnClickListener {
                                fluxo.icone = nomeIcone
                                desenharIcones()
                                desenharPrevia()
                            }
                            val params = LinearLayout.LayoutParams(
                                dp(48), dp(48))
                            if (i % 6 != 0) params.leftMargin = dp(9)
                            caixa.layoutParams = params
                            fileira?.addView(caixa)
                        }
                    }
                }
                margem(iconesContainer, 9)
                conteudo.addView(iconesContainer)
                desenharIcones()
            }
            val erro = texto(13f, { it.coralTexto }, negrito = true)
            margem(erro, 14)
            conteudo.addView(erro)
            val btnGravar = botao(
                if (fluxo.editandoId == null) "Criar atalho"
                else "Salvar alterações", "primario") {
                if (fluxo.nome.isBlank()) {
                    erro.text = "Dê um nome ao botão para salvar."
                    return@botao
                }
                dialogo.dismiss()
                gravarFluxo(fluxo)
            }
            margem(btnGravar, 8)
            conteudo.addView(btnGravar)
            desenharPrevia()
            desenharTamanhos()
            desenharCores()
            conteudo
        },
        textoNegativo = "Cancelar")
}

/**
 * Grava o fluxo na config preservando o resto: editando, só os
 * campos conhecidos do atalho mudam (id, página, posição e campos
 * desconhecidos ficam); criando, entra na primeira célula livre
 * da aba atual.
 */
private fun MainActivity.gravarFluxo(fluxo: FluxoAtalho) {
    val backup = copiaCfg() ?: return
    val tamanho = if (fluxo.tamanho in
        setOf("1x1", "2x1", "1x2", "2x2")) fluxo.tamanho else "1x1"
    val existente = fluxo.editandoId?.let { atalhoPorId(it) }
    if (existente != null) {
        existente.put("nome", fluxo.nome.trim())
        existente.put("tipo", fluxo.tipo)
        existente.put("alvo", fluxo.alvo)
        existente.put("icone", fluxo.icone)
        existente.put("cor", fluxo.cor)
        val tamanhoMudou = existente.optString("tamanho", "1x1") != tamanho
        existente.put("tamanho", tamanho)
        if (tamanhoMudou) {
            val (w, _) = dimsAtalho(existente)
            val pos = posicaoGuardada(existente)
            val pagina = existente.optString("pagina")
                .ifBlank { paginaAtualId }
            if (pos.coluna > 6 - w ||
                ocupantesLogico(pos, tamanho, fluxo.editandoId, pagina)
                    .isNotEmpty()) {
                val livre = primeiraLivre(tamanho, fluxo.editandoId,
                    pagina)
                existente.put("coluna", livre.coluna)
                existente.put("linha", livre.linha)
            }
        }
    } else {
        val pos = primeiraLivre(tamanho)
        atalhos().put(JSONObject()
            .put("id", novoIdAtalho())
            .put("nome", fluxo.nome.trim())
            .put("tipo", fluxo.tipo)
            .put("alvo", fluxo.alvo)
            .put("icone", fluxo.icone)
            .put("cor", fluxo.cor)
            .put("tamanho", tamanho)
            .put("coluna", pos.coluna)
            .put("linha", pos.linha)
            .put("pagina", paginaAtualId))
        cfg?.put("primeiroUso", false)
    }
    salvarCfg(backup)
}

// ---------- páginas / abas ----------

internal fun MainActivity.novaPagina() {
    if (paginas().length() >= 12) {
        aviso("Máximo de 12 páginas")
        return
    }
    dialogoTexto("Nova página", "Nome da página", "", "Criar página") { nome ->
        val backup = copiaCfg() ?: return@dialogoTexto
        val id = "pg" + System.currentTimeMillis().toString(36)
        paginas().put(JSONObject().put("id", id).put("nome", nome))
        paginaAtualId = id
        prefs.edit().putString("paginaAtual", id).apply()
        salvarCfg(backup)
    }
}

internal fun MainActivity.dialogoPaginas() {
    lateinit var dialogo: android.app.AlertDialog
    dialogo = dialogoFolha(
        rotuloDialogo = "PÁGINAS",
        titulo = "Suas páginas",
        conteudo = {
            val conteudo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val lista = paginas()
            for (i in 0 until lista.length()) {
                val pg = lista.optJSONObject(i) ?: continue
                val id = pg.optString("id")
                val nome = pg.optString("nome", "Página")
                val quantidade = atalhosDaPagina(id).size
                val cartao = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(13), dp(16), dp(13))
                }
                pintarSeixo(cartao, { it.cartaoSuave }, raio = 22)
                cartao.addView(texto(16f, { it.tinta }, negrito = true)
                    .apply {
                        text = nome + if (id == paginaAtualId)
                            "  ·  atual" else ""
                    })
                cartao.addView(texto(12.5f, { it.suave }).apply {
                    text = if (quantidade == 1) "1 atalho"
                        else "$quantidade atalhos"
                }.also { margem(it, 3) })
                val acoes = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                fun acao(rotuloAcao: String, executar: () -> Unit) {
                    val chip = pilula(rotuloAcao, selecionada = false) {
                        dialogo.dismiss()
                        executar()
                    }
                    val params = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                    if (acoes.childCount > 0) params.leftMargin = dp(8)
                    chip.layoutParams = params
                    acoes.addView(chip)
                }
                if (id != paginaAtualId) {
                    acao("Abrir") { trocarPagina(id) }
                }
                acao("Renomear") {
                    dialogoTexto("Renomear página", "Nome da página",
                        nome, "Salvar") { novoNome ->
                        val backup = copiaCfg() ?: return@dialogoTexto
                        pg.put("nome", novoNome)
                        salvarCfg(backup) { dialogoPaginas() }
                    }
                }
                if (i > 0) acao("↑") { moverPagina(i, -1) }
                if (i < lista.length() - 1) acao("↓") { moverPagina(i, 1) }
                if (lista.length() > 1) {
                    acao("Apagar") { apagarPagina(pg) }
                }
                margem(acoes, 11)
                cartao.addView(acoes)
                margem(cartao, if (i == 0) 0 else 12)
                conteudo.addView(cartao)
            }
            val btnNova = botao("+ Nova página", "primario") {
                dialogo.dismiss()
                novaPagina()
            }
            margem(btnNova, 18)
            conteudo.addView(btnNova)
            conteudo
        },
        textoNegativo = "Fechar")
}

private fun MainActivity.moverPagina(indice: Int, direcao: Int) {
    val lista = paginas()
    val destino = indice + direcao
    if (destino < 0 || destino >= lista.length()) return
    val backup = copiaCfg() ?: return
    val nova = JSONArray()
    for (i in 0 until lista.length()) {
        nova.put(when (i) {
            indice -> lista.opt(destino)
            destino -> lista.opt(indice)
            else -> lista.opt(i)
        })
    }
    cfg?.put("paginas", nova)
    salvarCfg(backup, silencioso = true) { dialogoPaginas() }
}

private fun MainActivity.apagarPagina(pagina: JSONObject) {
    val id = pagina.optString("id")
    val nome = pagina.optString("nome", "Página")
    val quantidade = atalhosDaPagina(id).size
    dialogoConfirmar("Apagar página",
        "Apagar a página \"$nome\"" +
            (if (quantidade > 0) " e seus $quantidade atalhos" else "") +
            "? Dá para desfazer depois.",
        "Apagar página", perigo = true) {
        val backup = copiaCfg() ?: return@dialogoConfirmar
        val restantes = JSONArray()
        val todos = atalhos()
        val primeiraId = paginas().optJSONObject(0)?.optString("id")
        for (i in 0 until todos.length()) {
            val a = todos.optJSONObject(i) ?: continue
            val paginaAtalho = a.optString("pagina")
                .ifBlank { primeiraId ?: "principal" }
            if (paginaAtalho != id) restantes.put(a)
        }
        cfg?.put("atalhos", restantes)
        val novasPaginas = JSONArray()
        val lista = paginas()
        for (i in 0 until lista.length()) {
            val pg = lista.optJSONObject(i) ?: continue
            if (pg.optString("id") != id) novasPaginas.put(pg)
        }
        cfg?.put("paginas", novasPaginas)
        if (paginaAtualId == id) {
            paginaAtualId = novasPaginas.optJSONObject(0)
                ?.optString("id") ?: "principal"
            prefs.edit().putString("paginaAtual", paginaAtualId).apply()
        }
        salvarCfg(backup) { dialogoPaginas() }
    }
}

// ---------- configurações ----------

private fun MainActivity.telaConfiguracoes(): View {
    val metrica = metricaGrade()
    val margemConfig = maxOf(metrica.margemDp,
        ((larguraDp() - 560f) / 2f).toInt())
    val externo = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(margemConfig), dp(16), dp(margemConfig), dp(44))
    }

    fun secao(titulo: String): LinearLayout {
        val cartao = cartaoColuna()
        cartao.addView(rotulo(titulo.uppercase()))
        margem(cartao, 16)
        externo.addView(cartao)
        return cartao
    }

    // Tema da maré.
    val cartaoTema = secao("Tema da maré")
    val opcoesTema = listOf(
        Triple("auto", "Automático",
            "A luz segue a hora do dia — agora é maré da ${mare.nome}"),
        Triple("baixa", "Maré baixa",
            "Areia clara o dia todo"),
        Triple("noite", "Maré da noite",
            "Mar escuro e lua, para a noite"))
    for ((modo, titulo, descricao) in opcoesTema) {
        val linha = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            contentDescription = titulo
        }
        pintarSeixo(linha, { it.cartaoSuave },
            borda = { m ->
                if (modoTemaMare == modo) m.verde else m.borda
            }, raio = 22,
            espessuraBorda = if (modoTemaMare == modo) 2 else 1)
        toque(linha)
        linha.addView(circuloIcone(
            when (modo) {
                "baixa" -> "sun"
                "noite" -> "moon"
                else -> "onda"
            },
            when (modo) {
                "baixa" -> "#d99a45"
                "noite" -> "#35705f"
                else -> "#3f8f7d"
            }, 44))
        val textos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textos.addView(texto(15.5f, { it.tinta }, negrito = true)
            .apply { text = titulo })
        textos.addView(texto(12.5f, { it.suave }).apply {
            text = descricao
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 2) })
        val paramsTextos = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsTextos.leftMargin = dp(13)
        textos.layoutParams = paramsTextos
        linha.addView(textos)
        if (modoTemaMare == modo) {
            val marca = texto(20f, { it.verde }, negrito = true).apply {
                text = "✓"
                gravity = Gravity.CENTER
            }
            marca.layoutParams = LinearLayout.LayoutParams(dp(32),
                LinearLayout.LayoutParams.WRAP_CONTENT)
            linha.addView(marca)
        }
        linha.setOnClickListener {
            if (modoTemaMare != modo) {
                definirModoTema(modo)
                desenharPainel()
            }
        }
        margem(linha, 12)
        cartaoTema.addView(linha)
    }

    // Conexão / este aparelho.
    val cartaoConexao = secao("Este aparelho")
    cartaoConexao.addView(texto(15.5f, { it.tinta }, negrito = true)
        .apply {
            text = nomePcAtual.ifBlank { "Computador pareado" }
        }.also { margem(it, 12) })
    cartaoConexao.addView(texto(13f, { it.suave }).apply {
        val endereco = (enderecoAtual ?: "")
            .removePrefix("http://").removePrefix("https://")
        text = when (estadoConexao) {
            "conectado" -> "Conectado · $endereco"
            "reconectando", "carregando" -> "Reconectando… · $endereco"
            else -> "Sem conexão agora · $endereco"
        }
        setLineSpacing(0f, 1.3f)
    }.also { margem(it, 4) })
    val btnReconectar = botao("Reconectar agora", "secundario") {
        estadoConexao = "reconectando"
        desenharPainel()
        carregarPainel()
        reconectarSilencioso()
    }
    margem(btnReconectar, 16)
    cartaoConexao.addView(btnReconectar)
    val linhaSair = linhaOpcao("logout", "#d99a45", "Sair",
        "Voltar à tela de conexão para trocar de PC. O " +
            "pareamento continua guardado.") {
        sairDoPainel()
    }
    margem(linhaSair, 12)
    cartaoConexao.addView(linhaSair)

    // Grade.
    val cartaoGrade = secao("Grade")
    if (podeEditar) {
        val btnAtualizarGrade = botao("Atualizar grade", "secundario") {
            aviso("Atualizando…")
            carregarPainel()
        }
        margem(btnAtualizarGrade, 14)
        cartaoGrade.addView(btnAtualizarGrade)
        val btnDesfazer = botao("Desfazer última alteração",
            "fantasma") {
            desfazer()
        }
        margem(btnDesfazer, 12)
        cartaoGrade.addView(btnDesfazer)
    } else {
        cartaoGrade.addView(texto(14f, { it.suave }).apply {
            text = "Este aparelho só pode executar atalhos — " +
                "editar foi bloqueado pelo dono do PC (modo " +
                "restrito/família)."
            setLineSpacing(0f, 1.35f)
        }.also { margem(it, 12) })
    }

    // Atualizações.
    val cartaoAtualizacao = secao("Atualizações")
    cartaoAtualizacao.addView(texto(14f, { it.suave }).apply {
        text = "Omn9 ${versaoAtualApp()} neste aparelho" +
            if (versaoPc.isNotBlank()) " · $versaoPc no PC" else ""
        setLineSpacing(0f, 1.3f)
    }.also { margem(it, 12) })
    val btnVerificar = botao("Verificar atualizações", "primario") {
        verificarAtualizacao(manual = true)
    }
    margem(btnVerificar, 14)
    cartaoAtualizacao.addView(btnVerificar)
    cartaoAtualizacao.addView(texto(12.5f, { it.suave }).apply {
        text = "Atualiza por cima, sem desinstalar — atalhos e " +
            "pareamento ficam."
        setLineSpacing(0f, 1.3f)
    }.also { margem(it, 10) })

    // Sobre.
    val cartaoSobre = secao("Sobre")
    val placa = placaLogo(150)
    margem(placa, 14)
    cartaoSobre.addView(placa)
    cartaoSobre.addView(texto(14f, { it.suave }).apply {
        text = "Omn9 ${versaoAtualApp()} · maré baixa\n" +
            "Teclas como pedras lisas sobre areia molhada: seu PC " +
            "a um toque, pela rede local. Agora é maré da " +
            "${mare.nome}."
        setLineSpacing(0f, 1.4f)
    }.also { margem(it, 14) })
    cartaoSobre.addView(linhaDaMare().also { margem(it, 18) })

    return externo
}
