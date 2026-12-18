package br.omn9.app

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.integration.android.IntentIntegrator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Calendar
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/**
 * Omn9 Android 2.0: aplicativo nativo por inteiro.
 *
 * Sem WebView: conexão, pareamento, grade de atalhos, edição e
 * configurações são telas Kotlin Views próprias, falando com o PC
 * pela API do servidor (/api/estado, /api/config, /api/action,
 * /api/programas, /api/desfazer). A grade guardada é a mesma do
 * painel do PC — páginas/abas, posição livre na grade lógica de 6
 * colunas, tamanho, ícone e cor — e salvar preserva campos que este
 * app não conhece (o JSON lido é modificado só no necessário).
 *
 * Ao abrir sem PC pareado, busca o PC na rede sozinho (descoberta
 * UDP) e lista pelo nome: tocar num PC envia o pedido de conexão e
 * o dono aprova na janela do computador, conferindo um código de 4
 * dígitos igual nos dois lados — sem digitar nada. QR code (câmera,
 * ZXing) e código de 6 dígitos ficam em "Outras formas de
 * conectar". A credencial fica no SharedPreferences; pareado, abre
 * direto na grade e reconecta sozinho se o IP do PC mudar.
 * Opções sempre no topo da página, nunca abaixo dos atalhos.
 *
 * Arquivos: MainActivity (maré, conexão, pareamento, atualização,
 * rede e estado), Painel (grade, edição, configurações), Icones
 * (símbolos desenhados + cache de ícones do PC), Catalogo
 * (funções prontas, cores, tamanhos).
 */
class MainActivity : Activity() {

    internal enum class Tela { CONEXAO, AGUARDANDO, PAINEL }

    // ---------- estrutura e telas fixas ----------
    internal lateinit var raiz: FrameLayout
    internal lateinit var fundoMare: FundoMareView
    internal lateinit var telaConexao: ScrollView
    internal lateinit var telaAguardando: ScrollView
    /** Suporte onde o painel nativo é (re)desenhado (Painel.kt). */
    internal lateinit var suportePainel: FrameLayout
    internal lateinit var colunaConexao: LinearLayout
    internal lateinit var colunaAguardando: LinearLayout
    internal lateinit var status: TextView
    internal lateinit var listaPcs: LinearLayout
    internal lateinit var campoEndereco: EditText
    internal lateinit var campoCodigo: EditText
    internal lateinit var secaoOutrasFormas: LinearLayout
    internal lateinit var aguardandoTitulo: TextView
    internal lateinit var aguardandoCodigo: TextView
    internal lateinit var aguardandoPontos: TextView
    internal lateinit var pontoStatus: View
    private val selosMare = mutableListOf<TextView>()
    private val pontosAguardando = mutableListOf<View>()
    private var pulsoStatus: ValueAnimator? = null

    // ---------- maré / tema ----------
    internal var mare: Mare = mareDaFase("tarde")
    /** "auto" (segue a hora), "baixa" (claro) ou "noite" (escuro). */
    internal var modoTemaMare: String = "auto"
    /**
     * Pinturas que se refazem quando a fase da maré muda, por
     * etiqueta: telas reconstruídas (painel, diálogo) limpam a sua
     * etiqueta antes de redesenhar, para não acumular view morta.
     */
    private val recolorir = mutableListOf<Pair<String, () -> Unit>>()
    internal var tagRecolorirAtual: String = "fixo"
    /** Geração do diálogo aberto (fechar um não apaga o próximo). */
    private var geracaoDialogo: Int = 0
    /** Diálogo aberto agora (a janela recolore junto na virada). */
    private var dialogoAtual: AlertDialog? = null

    // ---------- estado geral ----------
    internal val prefs by lazy { getSharedPreferences("omn9", Context.MODE_PRIVATE) }

    /** Leitura defensiva: dado guardado por versao antiga (ou
     *  corrompido) com tipo diferente NUNCA derruba a abertura;
     *  volta o padrao e a chave ruim e removida. */
    internal fun prefTexto(chave: String, padrao: String?): String? =
        runCatching {
            val v = prefs.all[chave]
            if (v is String) v else {
                if (v != null) prefs.edit().remove(chave).apply()
                padrao
            }
        }.getOrDefault(padrao)

    internal fun prefLongo(chave: String, padrao: Long): Long =
        runCatching {
            when (val v = prefs.all[chave]) {
                is Long -> v
                is Int -> v.toLong()
                is Number -> v.toLong()
                else -> {
                    if (v != null) prefs.edit().remove(chave).apply()
                    padrao
                }
            }
        }.getOrDefault(padrao)
    internal val handler = Handler(Looper.getMainLooper())
    internal var telaAtual: Tela = Tela.CONEXAO
    @Volatile private var solicitacaoGeracao = 0
    private var solicitacaoAtual: Triple<String, String, String>? = null
    @Volatile private var buscando = false

    // ---------- estado do painel ----------
    /** Endereço base do PC atual, ex.: http://192.168.0.10:8199 */
    internal var enderecoAtual: String? = null
    /** Config lida do PC (JSON cru: campos desconhecidos ficam). */
    internal var cfg: JSONObject? = null
    internal var podeEditar: Boolean = true
    internal var nomePcAtual: String = ""
    internal var versaoPc: String = ""
    internal var paginaAtualId: String = "principal"
    internal var modoEdicao: Boolean = false
    internal var mostrandoConfig: Boolean = false
    /** "carregando", "conectado", "sem" ou "reconectando". */
    internal var estadoConexao: String = "carregando"
    internal var ultimoCarregamento: Long = 0
    /** Invalida respostas assíncronas de um painel que já saiu. */
    @Volatile internal var geracaoPainel: Int = 0
    @Volatile private var reconectando: Boolean = false
    /** Ponto de conexão do topo do painel (atualizado sem redesenhar). */
    internal var pontoConexaoPainel: View? = null
    /** Rolagem da grade atual, para preservar posição ao redesenhar. */
    internal var rolagemPainel: ScrollView? = null
    /** Atalho selecionado no "mover tocando" do modo de edição. */
    internal var selecionadoMoverId: String? = null

    internal fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    internal fun dpF(v: Float): Float = v * resources.displayMetrics.density

    /** Largura/altura úteis em dp (janela do app, não só a tela:
     *  vale também em tela dividida). */
    internal fun larguraDp(): Float {
        val config = resources.configuration
        return if (config.screenWidthDp > 0) config.screenWidthDp.toFloat()
        else resources.displayMetrics.widthPixels /
            resources.displayMetrics.density
    }

    internal fun alturaDp(): Float {
        val config = resources.configuration
        return if (config.screenHeightDp > 0)
            config.screenHeightDp.toFloat()
        else resources.displayMetrics.heightPixels /
            resources.displayMetrics.density
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Primeira coisa (2.0.2): rede de seguranca para erro fora
        // deste try/catch (thread de fundo, ciclo de vida).
        RedeDeSeguranca.instalar(this)
        super.onCreate(savedInstanceState)
        // Abertura blindada (2.0.1): nenhum dado antigo, recurso ou
        // desenho pode derrubar o app na abertura. Se algo falhar,
        // mostra tela segura com caminho de volta, em vez de fechar.
        try {
            iniciar()
        } catch (t: Throwable) {
            Log.e("Omn9", "Falha na abertura", t)
            runCatching { telaSegura() }
        }
    }

    /** Tela minima de recuperacao: tentar de novo ou recomecar a
     *  conexao (apaga so o guardado NESTE aparelho; a grade e os
     *  atalhos moram no PC e nao sao tocados). */
    private fun telaSegura() {
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            setBackgroundColor(cor("#F6E0C6"))
        }
        coluna.addView(TextView(this).apply {
            text = "Omn9"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(cor("#4C2A18"))
        })
        coluna.addView(TextView(this).apply {
            text = "Algo guardado neste aparelho impediu a abertura. " +
                "Sua grade continua no PC. Tente de novo; se " +
                "continuar, recomece a conexao e pareie outra vez."
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(cor("#4C2A18"))
            setPadding(0, dp(16), 0, dp(20))
        })
        coluna.addView(Button(this).apply {
            text = "Tentar de novo"
            isAllCaps = false
            setOnClickListener { recreate() }
        })
        coluna.addView(Button(this).apply {
            text = "Recomecar a conexao"
            isAllCaps = false
            setOnClickListener {
                runCatching {
                    prefs.edit().clear().apply()
                    runCatching { cacheDir.deleteRecursively() }
                }
                recreate()
            }
        })
        setContentView(coluna)
    }

    private fun iniciar() {
        // Tela acesa enquanto o painel está aberto (controle de sofá).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        CacheIcones.preparar(this)
        modoTemaMare = prefTexto("temaMare", "auto") ?: "auto"
        paginaAtualId = prefTexto("paginaAtual", "principal")
            ?: "principal"
        mare = mareDoDia()

        telaConexao = montarTelaConexao()
        // Tela de aguardando so e montada quando um pedido acontece:
        // menos trabalho (e menos risco) na abertura.
        telaAguardando = ScrollView(this)
        fundoMare = FundoMareView(this)
        suportePainel = FrameLayout(this)
        suportePainel.visibility = View.GONE

        raiz = FrameLayout(this)
        raiz.addView(fundoMare, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(suportePainel, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaConexao, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaAguardando, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        telaAguardando.visibility = View.GONE
        setContentView(raiz)
        aplicarMare()
        telaCheia()
        agendarViradaDaMare()

        // Atualizacao so depois da primeira tela de pe (2.0.2):
        // nada de rede compete com a abertura.
        handler.postDelayed(
            { runCatching { verificarAtualizacao(manual = false) } },
            2500)
        val endereco = prefTexto("endereco", null)
        val credencial = prefTexto("credencial", "") ?: ""
        if (endereco != null && credencial.isNotEmpty()) {
            abrirPainel(endereco)
        } else {
            if (endereco != null) campoEndereco.setText(
                endereco.removePrefix("http://").removePrefix("https://"))
            mostrarConexao(null)
            buscarNaRede()
        }
    }

    // ---------- identidade Maré baixa ----------
    // Mesma cara do site de apresentação: areia quente, tinta marrom,
    // verde-água, coral e âmbar, com a paisagem viva atrás (céu,
    // sol/lua, mar com crista definida, areia em primeiro plano) e o
    // nível da maré mudando com a hora do dia (madrugada 0–5, manhã
    // 5–12, tarde 12–17, entardecer 17–20, noite 20–24). Todo texto
    // mora sobre cartão/folha sólida ou botão sólido — nunca direto
    // sobre a paisagem — com contraste de pelo menos 4.5:1 nas cinco
    // fases. O logo 9-onda mora numa placa de areia clara (como uma
    // concha), para a tinta marrom dele ler bem em qualquer fase.
    // O modo do tema (Configurações) pode fixar Maré baixa (claro)
    // ou Maré da noite (escuro); no automático a luz segue a hora.

    internal data class Mare(
        val nome: String,
        val ceuTopo: Int,
        val ceuMeio: Int,
        val mar: Int,
        val marFundo: Int,
        val espuma: Int,
        val areia: Int,
        val areiaFrente: Int,
        val nivelMare: Float,
        val nivelAreia: Float,
        val tinta: Int,
        val suave: Int,
        val verde: Int,
        val verdeProfundo: Int,
        val coral: Int,
        val coralTexto: Int,
        val ambar: Int,
        val cartao: Int,
        val cartaoSuave: Int,
        val borda: Int,
        val luz: Int,
        val escuro: Boolean
    )

    internal fun cor(hex: String): Int = Color.parseColor(hex)

    internal fun comAlfa(corBase: Int, alfa: Int): Int =
        Color.argb(alfa, Color.red(corBase), Color.green(corBase),
            Color.blue(corBase))

    /** Mistura duas cores: fração 0 = a, 1 = b. */
    internal fun misturar(a: Int, b: Int, fracao: Float): Int {
        val f = fracao.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt())
    }

    /** Fase do dia pela hora local (as cinco faixas da maré). */
    private fun faseDaHora(): String {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hora) {
            in 0..4 -> "madrugada"
            in 5..11 -> "manhã"
            in 12..16 -> "tarde"
            in 17..19 -> "entardecer"
            else -> "noite"
        }
    }

    /** Maré efetiva: a fase da hora, respeitando o modo do tema. */
    internal fun mareDoDia(): Mare {
        val fase = faseDaHora()
        return when (modoTemaMare) {
            // Maré baixa fixa: fases claras acompanham a hora; de
            // noite/madrugada fica na manhã (areia fresca).
            "baixa" -> mareDaFase(
                if (fase in listOf("manhã", "tarde", "entardecer")) fase
                else "manhã")
            // Maré da noite fixa: noite, ou madrugada de madrugada.
            "noite" -> mareDaFase(
                if (fase == "madrugada") "madrugada" else "noite")
            else -> mareDaFase(fase)
        }
    }

    private fun mareDaFase(fase: String): Mare {
        return when (fase) {
            "madrugada" -> Mare(
                nome = "madrugada",
                ceuTopo = cor("#102E2E"), ceuMeio = cor("#1D4542"), mar = cor("#1E4A47"),
                marFundo = cor("#122E2E"), espuma = cor("#CFE8DC"),
                areiaFrente = cor("#3A4A3E"), nivelMare = 0.74f,
                nivelAreia = 0.80f,
                areia = cor("#2C3A33"), tinta = cor("#FFF1DC"),
                suave = cor("#D8C3A5"), verde = cor("#7FC8BC"),
                verdeProfundo = cor("#2E6B64"), coral = cor("#F2A07E"),
                coralTexto = cor("#F2A07E"),
                ambar = cor("#E9B44C"), cartao = cor("#1E3D3A"),
                cartaoSuave = cor("#274843"), borda = cor("#3E6B62"),
                luz = cor("#F7E7C3"), escuro = true)
            "manhã" -> Mare(
                nome = "manhã",
                ceuTopo = cor("#FDEBD2"), ceuMeio = cor("#F9E0BE"), mar = cor("#6FAFA2"),
                marFundo = cor("#2E625B"), espuma = cor("#FFF6E6"),
                areiaFrente = cor("#F7DCB4"), nivelMare = 0.66f,
                nivelAreia = 0.84f,
                areia = cor("#F3D3AC"), tinta = cor("#4C2A18"),
                suave = cor("#6B4E39"), verde = cor("#2E625B"),
                verdeProfundo = cor("#214F4E"), coral = cor("#E8835F"),
                coralTexto = cor("#B44A2A"),
                ambar = cor("#D99A2B"), cartao = cor("#FFF8EC"),
                cartaoSuave = cor("#FBEEDC"), borda = cor("#D9B98F"),
                luz = cor("#FFD98A"), escuro = false)
            "entardecer" -> Mare(
                nome = "entardecer",
                ceuTopo = cor("#FBD9B8"), ceuMeio = cor("#F6C39A"), mar = cor("#6E9484"),
                marFundo = cor("#2A5F5B"), espuma = cor("#FFE3C2"),
                areiaFrente = cor("#F0BC90"), nivelMare = 0.64f,
                nivelAreia = 0.86f,
                areia = cor("#E8AC82"), tinta = cor("#4A2415"),
                suave = cor("#6E3F2B"), verde = cor("#2A5F5B"),
                verdeProfundo = cor("#1E4A47"), coral = cor("#DE6B4A"),
                coralTexto = cor("#9E3B20"),
                ambar = cor("#D98E32"), cartao = cor("#FFF3E2"),
                cartaoSuave = cor("#FBE3CC"), borda = cor("#D9A276"),
                luz = cor("#FF9E64"), escuro = false)
            "noite" -> Mare(
                nome = "noite",
                ceuTopo = cor("#1B3A3A"), ceuMeio = cor("#2A4A44"), mar = cor("#26504C"),
                marFundo = cor("#16302E"), espuma = cor("#D8EAD9"),
                areiaFrente = cor("#4A4B3C"), nivelMare = 0.70f,
                nivelAreia = 0.82f,
                areia = cor("#3A3B30"), tinta = cor("#FFF1DC"),
                suave = cor("#DEC7A8"), verde = cor("#8FD0C2"),
                verdeProfundo = cor("#35706A"), coral = cor("#F2A07E"),
                coralTexto = cor("#F2A07E"),
                ambar = cor("#E9B44C"), cartao = cor("#22423E"),
                cartaoSuave = cor("#2B4F49"), borda = cor("#47776C"),
                luz = cor("#F7E7C3"), escuro = true)
            else -> Mare(
                nome = "tarde",
                ceuTopo = cor("#FFF0D6"), ceuMeio = cor("#F8DCB4"), mar = cor("#5FA79B"),
                marFundo = cor("#245A54"), espuma = cor("#FFFBEE"),
                areiaFrente = cor("#F5D6A8"), nivelMare = 0.60f,
                nivelAreia = 0.88f,
                areia = cor("#EFC99B"), tinta = cor("#4C2A18"),
                suave = cor("#6B4E39"), verde = cor("#2E6B64"),
                verdeProfundo = cor("#1E4A47"), coral = cor("#E67A52"),
                coralTexto = cor("#B04424"),
                ambar = cor("#C98A1F"), cartao = cor("#FFFAF0"),
                cartaoSuave = cor("#FBEEDC"), borda = cor("#D9B98F"),
                luz = cor("#FFC65C"), escuro = false)
        }
    }

    /** Registra uma pintura que se refaz quando a fase da maré muda. */
    internal fun aoRecolorir(pintar: () -> Unit) {
        recolorir.add(tagRecolorirAtual to pintar)
        runCatching { pintar() }
            .onFailure { Log.e("Omn9", "Recolorir falhou", it) }
    }

    /** Esquece as pinturas de uma tela reconstruída/diálogo fechado. */
    internal fun limparRecolorir(tag: String) {
        recolorir.removeAll { it.first == tag }
    }

    /** Esquece uma família de etiquetas ("dialogo", "dialogo-lista"…). */
    internal fun limparRecolorirPrefixo(prefixo: String) {
        recolorir.removeAll { it.first.startsWith(prefixo) }
    }

    internal fun aplicarMare() {
        mare = mareDoDia()
        val selo = when (modoTemaMare) {
            "baixa" -> "maré baixa · tema claro"
            "noite" -> "maré da noite · tema escuro"
            else -> "maré da ${mare.nome} · o visual muda com a hora do dia"
        }
        for (s in selosMare) s.text = selo
        // Cópia: uma pintura pode registrar outra ao redesenhar.
        for ((_, pintar) in recolorir.toList()) runCatching { pintar() }
        if (::fundoMare.isInitialized) fundoMare.invalidate()
        dialogoAtual?.takeIf { it.isShowing }?.window
            ?.setBackgroundDrawable(formaSeixo(30).apply {
                setColor(mare.cartao)
                setStroke(dp(1), mare.borda)
            })
        window.statusBarColor = mare.ceuTopo
        window.navigationBarColor = mare.areia
        window.setBackgroundDrawable(ColorDrawable(mare.areia))
        if (::raiz.isInitialized) telaCheia()
    }

    internal fun aplicarMareSeMudou() {
        if (mareDoDia().nome != mare.nome) aplicarMare()
    }

    /** Troca o modo do tema (Configurações) e recolore tudo na hora. */
    internal fun definirModoTema(modo: String) {
        modoTemaMare = modo
        prefs.edit().putString("temaMare", modo).apply()
        aplicarMare()
        agendarViradaDaMare()
    }

    private val relogioMare = object : Runnable {
        override fun run() {
            runCatching {
                aplicarMareSeMudou()
                agendarViradaDaMare()
            }.onFailure { Log.e("Omn9", "Virada da mare falhou", it) }
        }
    }

    /** Acorda na virada da fase (5h, 12h, 17h, 20h, 0h) mesmo com o
     *  app aberto o tempo todo: a maré muda sozinha, em todas as
     *  telas e diálogos, sem precisar fechar e abrir. */
    internal fun agendarViradaDaMare() {
        handler.removeCallbacks(relogioMare)
        val agora = Calendar.getInstance()
        val proxima = Calendar.getInstance().apply {
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 1)
            set(Calendar.MILLISECOND, 0)
        }
        val fronteiras = listOf(5, 12, 17, 20, 24)
        val hora = agora.get(Calendar.HOUR_OF_DAY)
        val alvo = fronteiras.first { it > hora }
        if (alvo == 24) {
            proxima.add(Calendar.DAY_OF_YEAR, 1)
            proxima.set(Calendar.HOUR_OF_DAY, 0)
        } else {
            proxima.set(Calendar.HOUR_OF_DAY, alvo)
        }
        val espera = (proxima.timeInMillis - agora.timeInMillis)
            .coerceAtLeast(1000L)
        handler.postDelayed(relogioMare, espera)
    }

    /** Fundo vivo, espelhando o site: céu em degradê, sol/lua com
     *  halo, mar com crista de espuma definida (o nível sobe e desce
     *  conforme a fase do dia), ondas translúcidas dentro do mar e
     *  areia em primeiro plano como camada própria, com faixa úmida,
     *  espuma na beira e seixos. Respira devagar, a ~11 quadros/s:
     *  movimento de maré não precisa de 60fps nem gastar bateria. */
    internal inner class FundoMareView(context: Context) : View(context) {
        private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
        private var fase = 0f
        var ativo: Boolean = true
        private val tique = object : Runnable {
            override fun run() {
                runCatching {
                    if (!ativo || visibility != View.VISIBLE) return
                    fase = (fase + 0.0056f) % 1f
                    invalidate()
                    handler.postDelayed(this, 90)
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            handler.removeCallbacks(tique)
            handler.post(tique)
        }

        override fun onDetachedFromWindow() {
            handler.removeCallbacks(tique)
            super.onDetachedFromWindow()
        }

        fun retomar() {
            handler.removeCallbacks(tique)
            if (ativo) handler.post(tique)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            runCatching { desenharFundo(canvas) }
        }

        private fun desenharFundo(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val m = mare
            val volta = fase * 2f * PI.toFloat()

            fun curva(baseY: Float, amplitude: Float,
                      deslocamento: Float, ciclos: Float): Path {
                val caminho = Path()
                val passos = 28
                for (p in 0..passos) {
                    val x = w * p / passos
                    val y = baseY + sin(
                        (p.toFloat() / passos) * 2f * PI.toFloat() *
                            ciclos + deslocamento) * amplitude
                    if (p == 0) caminho.moveTo(x, y)
                    else caminho.lineTo(x, y)
                }
                return caminho
            }

            fun camada(baseY: Float, amplitude: Float,
                       deslocamento: Float, ciclos: Float): Path {
                val caminho = curva(baseY, amplitude, deslocamento, ciclos)
                caminho.lineTo(w, h)
                caminho.lineTo(0f, h)
                caminho.close()
                return caminho
            }

            fun traco(corTraco: Int, alfa: Int, larguraDp: Float) {
                pincel.style = Paint.Style.STROKE
                pincel.strokeWidth =
                    dp(larguraDp.toInt().coerceAtLeast(1)).toFloat()
                pincel.strokeCap = Paint.Cap.ROUND
                pincel.shader = null
                pincel.color = comAlfa(corTraco, alfa)
            }

            // Céu em degradê atrás de tudo.
            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, 0f, 0f, h * 0.78f,
                intArrayOf(m.ceuTopo, m.ceuMeio),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, pincel)
            pincel.shader = null

            // Sol (ou lua) com halo, alto à direita.
            val cx = w * 0.84f
            val cy = h * if (m.escuro) 0.10f else 0.13f
            val raio = minOf(w, h) * 0.085f
            pincel.color = comAlfa(m.luz, 26)
            canvas.drawCircle(cx, cy, raio * 2.3f, pincel)
            pincel.color = comAlfa(m.luz, 40)
            canvas.drawCircle(cx, cy, raio * 1.55f, pincel)
            pincel.color = comAlfa(m.luz, 235)
            canvas.drawCircle(cx, cy, raio, pincel)
            if (m.escuro) {
                pincel.color = comAlfa(m.ceuMeio, 70)
                canvas.drawCircle(cx - raio * 0.3f, cy - raio * 0.15f,
                    raio * 0.18f, pincel)
                canvas.drawCircle(cx + raio * 0.25f, cy + raio * 0.3f,
                    raio * 0.13f, pincel)
            }

            // Seixos discretos flutuando no céu, nas bordas.
            val seixosCeu = listOf(
                Triple(0.07f, 0.22f, m.coral),
                Triple(0.94f, 0.30f, m.ambar)
            )
            for ((i, seixo) in seixosCeu.withIndex()) {
                val sx = w * seixo.first
                val sy = h * seixo.second
                val largura = dp(30 + i * 10).toFloat()
                pincel.color = comAlfa(seixo.third, if (m.escuro) 46 else 36)
                canvas.save()
                canvas.rotate(-16f + i * 22f, sx, sy)
                canvas.drawOval(RectF(sx - largura / 2, sy - largura * 0.27f,
                    sx + largura / 2, sy + largura * 0.27f), pincel)
                canvas.restore()
            }

            // Mar: camada própria, nível variando por fase.
            val cristaY = h * m.nivelMare + sin(volta) * dp(3).toFloat()
            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, cristaY, 0f, h,
                intArrayOf(m.mar, m.marFundo),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPath(
                camada(cristaY, dp(7).toFloat(), volta, 1.5f), pincel)
            pincel.shader = null

            val faixaMar = h * m.nivelAreia - cristaY
            if (faixaMar > dp(24)) {
                traco(m.espuma, 58, 2f)
                canvas.drawPath(curva(cristaY + faixaMar * 0.38f,
                    dp(5).toFloat(), -volta + 0.8f, 1.5f), pincel)
                traco(m.espuma, 40, 2f)
                canvas.drawPath(curva(cristaY + faixaMar * 0.68f,
                    dp(5).toFloat(), volta + 2.1f, 1.5f), pincel)
            }

            traco(m.espuma, 215, 3f)
            canvas.drawPath(
                curva(cristaY, dp(7).toFloat(), volta, 1.5f), pincel)
            traco(m.espuma, 84, 2f)
            canvas.drawPath(curva(cristaY + dp(12).toFloat(),
                dp(6).toFloat(), volta + 0.9f, 1.5f), pincel)

            // Areia em primeiro plano.
            val areiaY = h * m.nivelAreia +
                sin(volta + 1.2f) * dp(2).toFloat()
            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, areiaY, 0f, h,
                intArrayOf(m.areiaFrente, m.areia),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPath(
                camada(areiaY, dp(6).toFloat(), 0.6f, 1f), pincel)
            pincel.shader = null

            traco(m.marFundo, 56, 9f)
            canvas.drawPath(curva(areiaY + dp(9).toFloat(),
                dp(6).toFloat(), 0.6f, 1f), pincel)
            traco(m.espuma, 168, 2f)
            canvas.drawPath(
                curva(areiaY, dp(6).toFloat(), 0.6f, 1f), pincel)

            pincel.style = Paint.Style.FILL
            val seixosAreia = listOf(
                Triple(0.08f, 0.945f, m.coral),
                Triple(0.90f, 0.925f, m.verde),
                Triple(0.76f, 0.972f, m.ambar),
                Triple(0.20f, 0.982f, m.verde)
            )
            for ((i, seixo) in seixosAreia.withIndex()) {
                val sx = w * seixo.first
                val sy = h * seixo.second
                val largura = dp(26 + i * 6).toFloat()
                pincel.color = comAlfa(seixo.third, if (m.escuro) 72 else 58)
                canvas.save()
                canvas.rotate(-18f + i * 13f, sx, sy)
                canvas.drawOval(RectF(sx - largura / 2, sy - largura * 0.27f,
                    sx + largura / 2, sy + largura * 0.27f), pincel)
                canvas.restore()
            }
        }
    }

    // ---------- peças da composição ----------

    /** Cantos assimétricos de seixo: nenhum cartão é um retângulo igual. */
    internal fun formaSeixo(raio: Int): GradientDrawable {
        val r = dp(raio).toFloat()
        val r2 = dp((raio * 0.45f).toInt().coerceAtLeast(6)).toFloat()
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(r, r, r2, r2, r, r, r2, r2)
        }
    }

    internal fun pintarSeixo(
        v: View,
        preenchimento: (Mare) -> Int,
        borda: (Mare) -> Int = { it.borda },
        raio: Int = 26,
        espessuraBorda: Int = 1
    ) {
        v.elevation = dp(3).toFloat()
        aoRecolorir {
            v.background = formaSeixo(raio).apply {
                setColor(preenchimento(mare))
                setStroke(dp(espessuraBorda), borda(mare))
            }
        }
    }

    /** Cartão sólido que agrupa textos: nenhum texto fica direto
     *  sobre a paisagem. */
    internal fun cartaoColuna(suave: Boolean = false): LinearLayout {
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }
        pintarSeixo(cartao,
            { if (suave) it.cartaoSuave else it.cartao }, raio = 30)
        return cartao
    }

    /** Microinteração de toque: afunda um fio e volta com respiro,
     *  com ondulação coral — sem roubar o clique de ninguém. */
    internal fun toque(v: View) {
        if (v is Button) v.stateListAnimator = null
        aoRecolorir {
            val mascara = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.WHITE)
            }
            v.foreground = RippleDrawable(
                ColorStateList.valueOf(comAlfa(mare.coral, 64)), null, mascara)
        }
        v.setOnTouchListener { vista, evento ->
            when (evento.actionMasked) {
                MotionEvent.ACTION_DOWN -> vista.animate()
                    .scaleX(0.975f).scaleY(0.975f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    vista.animate().scaleX(1f).scaleY(1f)
                        .setDuration(220)
                        .setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }
    }

    internal fun texto(
        tamanho: Float,
        corDoTexto: (Mare) -> Int,
        serifada: Boolean = false,
        negrito: Boolean = false
    ): TextView {
        return TextView(this).apply {
            textSize = tamanho
            typeface = when {
                serifada -> Typeface.create("serif",
                    if (negrito) Typeface.BOLD else Typeface.NORMAL)
                negrito -> Typeface.create("sans-serif-medium", Typeface.BOLD)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
            aoRecolorir { setTextColor(corDoTexto(mare)) }
        }
    }

    /** Rótulo pequeno espaçado, sempre sobre cartão sólido. */
    internal fun rotulo(rotuloTexto: String): TextView {
        return texto(11f, { it.verde }, negrito = true).apply {
            text = rotuloTexto
            letterSpacing = 0.18f
        }
    }

    private fun seloDaMare(): TextView {
        val selo = texto(10.5f, { it.verde }, negrito = true).apply {
            letterSpacing = 0.02f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        aoRecolorir {
            selo.background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(mare.cartao)
                setStroke(dp(1), mare.borda)
            }
        }
        selosMare.add(selo)
        selo.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        return selo
    }

    /** Logo sobre placa de areia clara: lê bem em qualquer fase. */
    internal fun placaLogo(larguraDp: Int): FrameLayout {
        val placa = FrameLayout(this)
        placa.background = formaSeixo(30).apply {
            setColor(cor("#FFF3DF"))
            setStroke(dp(1), cor("#E8C39A"))
        }
        placa.elevation = dp(4).toFloat()
        placa.setPadding(dp(20), dp(14), dp(20), dp(10))
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo_omn9)
            contentDescription = "Omn9"
            adjustViewBounds = true
        }
        logo.layoutParams = FrameLayout.LayoutParams(
            dp(larguraDp), dp((larguraDp * 0.402f).toInt()))
        placa.addView(logo)
        placa.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        return placa
    }

    internal fun botao(
        rotuloBotao: String,
        estilo: String,
        aoTocar: () -> Unit
    ): Button {
        return Button(this).apply {
            text = rotuloBotao
            textSize = if (estilo == "fantasma") 13.5f else 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isAllCaps = false
            letterSpacing = 0.01f
            minHeight = dp(if (estilo == "fantasma") 48 else 58)
            elevation = dp(4).toFloat()
            setPadding(dp(20), dp(13), dp(20), dp(13))
            aoRecolorir {
                val cores = when (estilo) {
                    "primario" -> intArrayOf(mare.verdeProfundo,
                        mare.marFundo)
                    "coral" -> intArrayOf(mare.ambar, mare.coral,
                        mare.ambar)
                    "fantasma" -> intArrayOf(mare.cartao, mare.cartao)
                    else -> intArrayOf(mare.cartao, mare.cartaoSuave)
                }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, cores).apply {
                    val r = dp(24).toFloat()
                    val r2 = dp(11).toFloat()
                    cornerRadii = floatArrayOf(r, r, r2, r2, r, r, r2, r2)
                    setStroke(dp(1),
                        if (estilo == "primario") mare.verde
                        else mare.borda)
                }
                setTextColor(when (estilo) {
                    "primario" -> cor("#FFF8EE")
                    "coral" -> cor("#2A1206")
                    "fantasma" -> mare.verde
                    else -> mare.tinta
                })
            }
            toque(this)
            setOnClickListener { aoTocar() }
        }
    }

    internal fun campo(
        dica: String,
        numerico: Boolean,
        codigoGrande: Boolean = false,
        uri: Boolean = true,
        capitalizar: Boolean = false
    ): EditText {
        return EditText(this).apply {
            hint = dica
            textSize = if (codigoGrande) 23f else 16f
            typeface = if (codigoGrande)
                Typeface.create("monospace", Typeface.BOLD)
            else Typeface.create("sans-serif", Typeface.NORMAL)
            if (codigoGrande) {
                gravity = Gravity.CENTER
                letterSpacing = 0.35f
            }
            isSingleLine = true
            inputType = when {
                numerico -> InputType.TYPE_CLASS_NUMBER
                uri -> InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_URI
                capitalizar -> InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                else -> InputType.TYPE_CLASS_TEXT
            }
            imeOptions = EditorInfo.IME_ACTION_DONE
            minHeight = dp(if (codigoGrande) 66 else 58)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            var focado = false
            fun pintar() {
                background = formaSeixo(20).apply {
                    setColor(mare.cartao)
                    setStroke(dp(if (focado) 2 else 1),
                        if (focado) mare.coral else mare.borda)
                }
                setTextColor(mare.tinta)
                setHintTextColor(mare.suave)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    textCursorDrawable = GradientDrawable().apply {
                        setColor(mare.coral)
                        setSize(dp(2), dp(22))
                    }
                }
            }
            aoRecolorir { pintar() }
            setOnFocusChangeListener { _, temFoco ->
                focado = temFoco
                pintar()
                animate().scaleX(if (temFoco) 1.012f else 1f)
                    .scaleY(if (temFoco) 1.012f else 1f)
                    .setDuration(180).start()
            }
        }
    }

    internal fun margem(v: View, topo: Int) {
        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        p.topMargin = dp(topo)
        v.layoutParams = p
    }

    /** Coluna estreita e centrada no tablet; respiro no celular. */
    internal fun margemLateral(): Int {
        return maxOf(26, ((larguraDp() - 560f) / 2f).toInt())
    }

    private fun colunaBase(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(dp(margemLateral()), dp(38), dp(margemLateral()),
                dp(52))
        }
    }

    private fun rolagem(coluna: LinearLayout): ScrollView {
        return ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            addView(coluna)
        }
    }

    /** Entrada em cascata: cada peça sobe como onda chegando. */
    private fun animarEntrada(coluna: LinearLayout) {
        for (i in 0 until coluna.childCount) {
            val filho = coluna.getChildAt(i)
            if (filho.visibility != View.VISIBLE) continue
            filho.animate().cancel()
            filho.alpha = 0f
            filho.translationY = dp(16).toFloat()
            filho.animate().alpha(1f).translationY(0f)
                .setStartDelay(minOf(i * 45L, 360L))
                .setDuration(420)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** Linha da maré: degradê coral → âmbar → verde-água. */
    internal fun linhaDaMare(): View {
        return View(this).apply {
            aoRecolorir {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(comAlfa(mare.coral, 0), mare.coral,
                        mare.ambar, mare.verde, comAlfa(mare.verde, 0))
                ).apply { cornerRadius = dp(999).toFloat() }
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }
    }

    /** Passo numerado do primeiro uso: círculo + texto leigo. */
    private fun linhaPasso(numero: Int, textoPasso: String): LinearLayout {
        val fileira = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val circulo = texto(14f, { cor("#FFF8EE") }, serifada = true,
            negrito = true).apply {
            text = "$numero"
            gravity = Gravity.CENTER
        }
        aoRecolorir {
            circulo.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mare.verdeProfundo)
            }
        }
        circulo.layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        fileira.addView(circulo)
        val rotuloPasso = texto(14.5f, { it.tinta }).apply {
            text = textoPasso
            setLineSpacing(0f, 1.25f)
        }
        val paramsPasso = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsPasso.leftMargin = dp(13)
        rotuloPasso.layoutParams = paramsPasso
        fileira.addView(rotuloPasso)
        return fileira
    }

    internal fun aviso(mensagem: String, longo: Boolean = false) {
        Toast.makeText(this, mensagem,
            if (longo) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    internal fun vibrar(ms: Long = 18) {
        runCatching {
            val vibrador = getSystemService(Context.VIBRATOR_SERVICE)
                as Vibrator
            vibrador.vibrate(VibrationEffect.createOneShot(
                ms.coerceIn(1, 200), VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    internal fun versaoAtualApp(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }

    /** Código de versão instalado (longVersionCode só existe do
     *  Android 9 em diante; minSdk é 26). */
    private fun codigoVersao(pacote: String): Long = try {
        val info = packageManager.getPackageInfo(pacote, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (e: Exception) { 0L }

    // ---------- tela de conexão / busca de PCs ----------

    private fun montarTelaConexao(): ScrollView {
        val coluna = colunaBase()
        colunaConexao = coluna

        coluna.addView(seloDaMare())
        val placa = placaLogo(212)
        (placa.layoutParams as LinearLayout.LayoutParams).topMargin = dp(18)
        coluna.addView(placa)

        val hero = cartaoColuna()
        hero.addView(rotulo("PAINEL DE ATALHOS · REDE LOCAL"))
        hero.addView(texto(34f, { it.tinta }, serifada = true,
            negrito = true).apply {
            text = "Seu PC,\nna palma da mão."
            setLineSpacing(0f, 1.04f)
        }.also { margem(it, 8) })
        hero.addView(texto(15.5f, { it.suave }).apply {
            text = "Conectar é rapidinho, em três passos — sem " +
                "digitar nada:"
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 12) })
        val passosConexao = listOf(
            "Instale no PC: abra o Omn9 no computador (se ele já " +
                "está aberto, este passo já está feito ✓).",
            "Abra o Omn9 no celular: você já está aqui. Toque no " +
                "seu PC na lista abaixo, no mesmo Wi-Fi dele.",
            "Aprove a conexão no PC: confira se o número é o " +
                "mesmo nos dois e toque em Aprovar lá."
        )
        for ((i, passo) in passosConexao.withIndex()) {
            hero.addView(linhaPasso(i + 1, passo)
                .also { margem(it, if (i == 0) 18 else 14) })
        }
        margem(hero, 28)
        coluna.addView(hero)

        // Cartão de estado com ponto pulsante, como boia na água.
        val cartaoEstado = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(15))
        }
        pintarSeixo(cartaoEstado, { it.cartaoSuave })
        pontoStatus = View(this)
        aoRecolorir {
            pontoStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mare.coral)
            }
        }
        pontoStatus.layoutParams = LinearLayout.LayoutParams(dp(11), dp(11))
        cartaoEstado.addView(pontoStatus)
        pulsoStatus = ValueAnimator.ofFloat(1f, 0.4f).apply {
            duration = 950
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
              runCatching {
                val v = it.animatedValue as Float
                pontoStatus.alpha = v
                val escala = 0.8f + v * 0.35f
                pontoStatus.scaleX = escala
                pontoStatus.scaleY = escala
              }
            }
            start()
        }
        status = texto(14.5f, { it.tinta }, negrito = true).apply {
            text = "Procurando a maré certa…"
            setLineSpacing(0f, 1.25f)
        }
        val paramsStatus = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsStatus.leftMargin = dp(13)
        status.layoutParams = paramsStatus
        cartaoEstado.addView(status)
        margem(cartaoEstado, 26)
        coluna.addView(cartaoEstado)

        val folhaPcs = cartaoColuna(suave = true)
        folhaPcs.addView(rotulo("COMPUTADORES NA REDE"))
        listaPcs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        margem(listaPcs, 6)
        folhaPcs.addView(listaPcs)

        val btnBuscar = botao("↻   Buscar de novo", "secundario") {
            buscarNaRede()
        }
        margem(btnBuscar, 16)
        folhaPcs.addView(btnBuscar)
        margem(folhaPcs, 30)
        coluna.addView(folhaPcs)

        val linha = linhaDaMare()
        (linha.layoutParams as LinearLayout.LayoutParams).topMargin = dp(34)
        coluna.addView(linha)

        // Outras formas: cartão que se abre como concha.
        secaoOutrasFormas = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        pintarSeixo(secaoOutrasFormas, { it.cartaoSuave }, raio = 30)
        val chevron = texto(22f, { it.coralTexto }, negrito = true).apply {
            text = "⌄"
            gravity = Gravity.CENTER
        }
        var expandido = false
        val cabecaOutras = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            isClickable = true
            isFocusable = true
            contentDescription = "Outras formas de conectar"
        }
        pintarSeixo(cabecaOutras, { it.cartao })
        toque(cabecaOutras)
        val textosOutras = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textosOutras.addView(texto(16.5f, { it.tinta }, negrito = true)
            .apply { text = "Outras formas de conectar" })
        textosOutras.addView(texto(13f, { it.suave }).apply {
            text = "QR code da câmera ou código de 6 dígitos"
        }.also { margem(it, 3) })
        textosOutras.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        cabecaOutras.addView(textosOutras)
        chevron.layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        cabecaOutras.addView(chevron)
        cabecaOutras.setOnClickListener {
            expandido = !expandido
            chevron.animate().rotation(if (expandido) 180f else 0f)
                .setDuration(280)
                .setInterpolator(DecelerateInterpolator()).start()
            if (expandido) {
                secaoOutrasFormas.visibility = View.VISIBLE
                secaoOutrasFormas.alpha = 0f
                secaoOutrasFormas.translationY = dp(-10).toFloat()
                secaoOutrasFormas.animate().alpha(1f).translationY(0f)
                    .setDuration(340)
                    .setInterpolator(DecelerateInterpolator()).start()
            } else {
                secaoOutrasFormas.animate().alpha(0f)
                    .translationY(dp(-8).toFloat()).setDuration(220)
                    .withEndAction {
                        if (!expandido) {
                            secaoOutrasFormas.visibility = View.GONE
                        }
                    }.start()
            }
        }
        margem(cabecaOutras, 22)
        coluna.addView(cabecaOutras)

        secaoOutrasFormas.addView(rotulo("PELA CÂMERA"))
        val btnQr = botao("Escanear o QR code do PC", "coral") {
            escanearQr()
        }
        margem(btnQr, 10)
        secaoOutrasFormas.addView(btnQr)
        secaoOutrasFormas.addView(texto(13f, { it.suave }).apply {
            text = "Aponte a câmera para o QR code (o " +
                "quadradinho) que aparece na janela do Omn9 no PC."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 10) })

        secaoOutrasFormas.addView(rotulo("PELO CÓDIGO")
            .also { margem(it, 26) })
        secaoOutrasFormas.addView(texto(13f, { it.suave }).apply {
            text = "O código de 6 dígitos aparece no PC: no botão " +
                "Aparelhos do painel, ou clicando no ícone do Omn9 " +
                "perto do relógio (a bandeja do Windows) → " +
                "Conectar aparelho."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 8) })
        secaoOutrasFormas.addView(texto(12.5f, { it.suave },
            negrito = true).apply {
                text = "Endereço do PC na rede (o IP dele)"
            }
            .also { margem(it, 16) })
        campoEndereco = campo("ex.: 192.168.0.10:8199", false)
        margem(campoEndereco, 7)
        secaoOutrasFormas.addView(campoEndereco)
        secaoOutrasFormas.addView(texto(12.5f, { it.suave },
            negrito = true).apply {
                text = "Código de 6 dígitos que apareceu no PC"
            }
            .also { margem(it, 16) })
        campoCodigo = campo("• • • • • •", true, codigoGrande = true)
        campoCodigo.setOnEditorActionListener { _, acao, _ ->
            if (acao == EditorInfo.IME_ACTION_DONE) {
                conectarComCodigo()
                true
            } else false
        }
        margem(campoCodigo, 7)
        secaoOutrasFormas.addView(campoCodigo)
        val btnCodigo = botao("Conectar com código", "primario") {
            conectarComCodigo()
        }
        margem(btnCodigo, 14)
        secaoOutrasFormas.addView(btnCodigo)
        margem(secaoOutrasFormas, 14)
        coluna.addView(secaoOutrasFormas)

        // Rodapé discreto: versão + atualizações.
        val rodape = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(8))
        }
        pintarSeixo(rodape, { it.cartaoSuave }, raio = 26)
        val textoVersao = texto(12.5f, { it.suave }).apply {
            text = "Omn9 ${versaoAtualApp()} · maré baixa"
        }
        textoVersao.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        rodape.addView(textoVersao)
        val btnAtualizacoes = botao("Verificar atualizações", "fantasma") {
            verificarAtualizacao(manual = true)
        }
        btnAtualizacoes.textSize = 12.5f
        btnAtualizacoes.setPadding(dp(14), dp(10), dp(14), dp(10))
        btnAtualizacoes.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        rodape.addView(btnAtualizacoes)
        margem(rodape, 36)
        coluna.addView(rodape)

        return rolagem(coluna)
    }

    /** Cartão-seixo de um PC encontrado. */
    private fun cartaoPc(pc: PcAchado): LinearLayout {
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(17), dp(16), dp(17), dp(16))
            isClickable = true
            isFocusable = true
            contentDescription = "Conectar a ${pc.nome}"
        }
        pintarSeixo(cartao, { it.cartao }, raio = 28)
        toque(cartao)

        val inicial = texto(21f, { cor("#FFF8EE") }, serifada = true,
            negrito = true).apply {
            text = pc.nome.trim().firstOrNull()?.uppercase() ?: "P"
            gravity = Gravity.CENTER
        }
        aoRecolorir {
            inicial.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mare.verdeProfundo)
                setStroke(dp(2), mare.coral)
            }
        }
        inicial.layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        cartao.addView(inicial)

        val textos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textos.addView(texto(18f, { it.tinta }, negrito = true).apply {
            text = pc.nome
        })
        textos.addView(texto(12.5f, { it.suave }).apply {
            text = pc.endereco.removePrefix("http://")
            typeface = Typeface.create("monospace", Typeface.NORMAL)
        }.also { margem(it, 2) })
        textos.addView(texto(12.5f, { it.coralTexto }, negrito = true).apply {
            text = "Toque para pedir conexão"
        }.also { margem(it, 5) })
        val paramsTextos = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsTextos.leftMargin = dp(15)
        textos.layoutParams = paramsTextos
        cartao.addView(textos)

        val seta = texto(30f, { it.coralTexto }, negrito = true).apply {
            text = "›"
            gravity = Gravity.CENTER
        }
        seta.layoutParams = LinearLayout.LayoutParams(dp(32),
            LinearLayout.LayoutParams.WRAP_CONTENT)
        cartao.addView(seta)

        cartao.setOnClickListener { tocarPc(pc) }
        cartao.alpha = 0f
        cartao.translationX = dp(26).toFloat()
        cartao.post {
            cartao.animate().alpha(1f).translationX(0f)
                .setDuration(420)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        return cartao
    }

    /** Seixo fantasma enquanto a busca varre a rede. */
    private fun esqueletoPc(): View {
        val v = View(this)
        pintarSeixo(v, { it.cartao }, raio = 28)
        v.alpha = 0.45f
        v.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(86))
        v.post { pulsarEsqueleto(v, 0.85f) }
        return v
    }

    private fun pulsarEsqueleto(v: View, destino: Float) {
        if (v.parent == null) return
        v.animate().alpha(destino).setDuration(650)
            .withEndAction {
                pulsarEsqueleto(v, if (destino > 0.6f) 0.4f else 0.85f)
            }.start()
    }

    // ---------- tela aguardando aprovação ----------

    private fun montarTelaAguardando(): ScrollView {
        val coluna = colunaBase()
        colunaAguardando = coluna

        coluna.addView(seloDaMare())
        val placa = placaLogo(168)
        (placa.layoutParams as LinearLayout.LayoutParams).topMargin = dp(18)
        coluna.addView(placa)

        val heroAguardando = cartaoColuna()
        heroAguardando.addView(rotulo("PEDIDO ENVIADO PELA REDE"))
        aguardandoTitulo = texto(30f, { it.tinta }, serifada = true,
            negrito = true).apply {
            setLineSpacing(0f, 1.12f)
        }
        margem(aguardandoTitulo, 10)
        heroAguardando.addView(aguardandoTitulo)
        heroAguardando.addView(texto(15f, { it.suave }).apply {
            text = "Agora olhe para o PC: confira se o número é " +
                "o mesmo nos dois e toque em Aprovar lá."
            setLineSpacing(0f, 1.3f)
        }.also { margem(it, 12) })
        margem(heroAguardando, 30)
        coluna.addView(heroAguardando)

        val cartaoCodigo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(24), dp(22), dp(24))
        }
        pintarSeixo(cartaoCodigo, { it.cartao }, borda = { it.coral },
            raio = 34, espessuraBorda = 2)
        cartaoCodigo.addView(rotulo("CÓDIGO DE CONFERÊNCIA"))
        aguardandoCodigo = texto(50f, { it.verde }, negrito = true).apply {
            typeface = Typeface.create("monospace", Typeface.BOLD)
            gravity = Gravity.CENTER
            letterSpacing = 0.16f
        }
        margem(aguardandoCodigo, 12)
        cartaoCodigo.addView(aguardandoCodigo)

        val fileiraPontos = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        pontosAguardando.clear()
        val coresPontos = listOf<(Mare) -> Int>(
            { it.coral }, { it.ambar }, { it.verde })
        for (corPonto in coresPontos) {
            val ponto = View(this)
            aoRecolorir {
                ponto.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(corPonto(mare))
                }
            }
            val paramsPonto = LinearLayout.LayoutParams(dp(10), dp(10))
            paramsPonto.leftMargin = dp(5)
            paramsPonto.rightMargin = dp(5)
            ponto.layoutParams = paramsPonto
            pontosAguardando.add(ponto)
            fileiraPontos.addView(ponto)
        }
        margem(fileiraPontos, 20)
        cartaoCodigo.addView(fileiraPontos)
        aguardandoPontos = texto(14f, { it.suave }, negrito = true).apply {
            text = "Aguardando aprovação"
            gravity = Gravity.CENTER
        }
        margem(aguardandoPontos, 12)
        cartaoCodigo.addView(aguardandoPontos)
        margem(cartaoCodigo, 26)
        coluna.addView(cartaoCodigo)

        val passos = listOf(
            "Confira se o número é o mesmo nos dois (celular e PC)",
            "Se for igual, toque em Aprovar na janela do PC; se " +
                "for diferente, recuse lá e cancele aqui",
            "A grade abre sozinha — e a conexão fica guardada " +
                "para a próxima vez"
        )
        val cartaoPassos = cartaoColuna()
        for ((i, passo) in passos.withIndex()) {
            cartaoPassos.addView(linhaPasso(i + 1, passo)
                .also { margem(it, if (i == 0) 0 else 16) })
        }
        margem(cartaoPassos, 28)
        coluna.addView(cartaoPassos)

        val btnCancelar = botao("Cancelar pedido", "secundario") {
            cancelarSolicitacao()
        }
        margem(btnCancelar, 34)
        coluna.addView(btnCancelar)
        val cartaoNota = cartaoColuna(suave = true)
        cartaoNota.addView(texto(12.5f, { it.suave }).apply {
            text = "Se não foi você que pediu, cancele aqui e recuse " +
                "no computador."
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        })
        margem(cartaoNota, 16)
        coluna.addView(cartaoNota)

        return rolagem(coluna)
    }

    // ---------- navegação entre telas ----------

    internal fun mostrarConexao(mensagem: String?) {
        telaAtual = Tela.CONEXAO
        geracaoPainel++
        pararBatimento()
        suportePainel.visibility = View.GONE
        telaConexao.visibility = View.VISIBLE
        telaAguardando.visibility = View.GONE
        if (mensagem != null) status.text = mensagem
        animarEntrada(colunaConexao)
    }

    private fun mostrarAguardando() {
        if (!::aguardandoTitulo.isInitialized) {
            val nova = montarTelaAguardando()
            val pai = telaAguardando.parent as? FrameLayout
            pai?.removeView(telaAguardando)
            telaAguardando = nova
            pai?.addView(nova, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
        }
        telaAtual = Tela.AGUARDANDO
        telaConexao.visibility = View.GONE
        suportePainel.visibility = View.GONE
        telaAguardando.visibility = View.VISIBLE
        animarEntrada(colunaAguardando)
    }

    /** Abre a grade nativa neste PC e carrega estado + config. */
    internal fun abrirPainel(endereco: String) {
        if (enderecoAtual != null && enderecoAtual != endereco) {
            cfg = null
            selecionadoMoverId = null
        }
        enderecoAtual = endereco
        prefs.edit().putString("endereco", endereco).apply()
        telaAtual = Tela.PAINEL
        modoEdicao = false
        mostrandoConfig = false
        estadoConexao = "carregando"
        telaConexao.visibility = View.GONE
        telaAguardando.visibility = View.GONE
        suportePainel.visibility = View.VISIBLE
        desenharPainel()
        carregarPainel()
        agendarBatimento()
    }

    /** Sair do painel: volta para a tela de conexão (trocar de PC)
     *  sem apagar o pareamento guardado. */
    internal fun sairDoPainel() {
        cfg = null
        modoEdicao = false
        mostrandoConfig = false
        mostrarConexao("Seu pareamento continua guardado. Toque no " +
            "seu PC para reconectar, ou em outro para trocar.")
        buscarNaRede()
    }

    // ---------- rede: cliente da API do PC ----------
    // Toda chamada leva a credencial do aparelho no cabeçalho
    // X-Omn9-Aparelho (o servidor só aceita aparelho pareado, token
    // do editor ou localhost). Funções bloqueantes: chamar em thread.

    internal data class RespostaHttp(val codigo: Int, val texto: String) {
        fun json(): JSONObject? =
            runCatching { JSONObject(texto) }.getOrNull()
        fun erro(): String? =
            json()?.optString("erro")?.takeIf { it.isNotBlank() }
    }

    internal fun credencial(): String =
        prefTexto("credencial", "") ?: ""

    /** Requisição JSON à API; null = sem rede/sem resposta. */
    internal fun requisicao(
        metodo: String,
        rota: String,
        corpo: JSONObject? = null,
        timeoutMs: Int = 6000,
        base: String? = enderecoAtual
    ): RespostaHttp? {
        val endereco = base ?: return null
        return try {
            val conexao = URL("$endereco$rota")
                .openConnection() as HttpURLConnection
            conexao.requestMethod = metodo
            conexao.connectTimeout = timeoutMs
            conexao.readTimeout = timeoutMs
            val cred = credencial()
            if (cred.isNotEmpty()) {
                conexao.setRequestProperty("X-Omn9-Aparelho", cred)
            }
            if (corpo != null) {
                conexao.doOutput = true
                conexao.setRequestProperty("Content-Type", "application/json")
                conexao.outputStream.use {
                    it.write(corpo.toString().toByteArray(Charsets.UTF_8))
                }
            }
            val texto = (if (conexao.responseCode in 200..299)
                conexao.inputStream else conexao.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            RespostaHttp(conexao.responseCode, texto)
        } catch (e: Exception) {
            null
        }
    }

    /** Bytes de um ícone do PC (/icons/… ou /api/programas/icone). */
    internal fun requisicaoBytes(rota: String): ByteArray? {
        val endereco = enderecoAtual ?: return null
        return try {
            val conexao = URL("$endereco$rota")
                .openConnection() as HttpURLConnection
            conexao.connectTimeout = 5000
            conexao.readTimeout = 8000
            val cred = credencial()
            if (cred.isNotEmpty()) {
                conexao.setRequestProperty("X-Omn9-Aparelho", cred)
            }
            if (conexao.responseCode !in 200..299) null
            else conexao.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }

    // ---------- config: leitura e escrita sem destruir dados ----------
    // cfg é o JSON cru vindo do PC. Editar mexe só nas chaves
    // conhecidas (atalhos/paginas/primeiroUso e, dentro do atalho,
    // os campos alterados): campo desconhecido de outra plataforma
    // atravessa o salvamento intacto.

    internal fun atalhos(): JSONArray {
        val atual = cfg ?: return JSONArray()
        var lista = atual.optJSONArray("atalhos")
        if (lista == null) {
            lista = JSONArray()
            atual.put("atalhos", lista)
        }
        return lista
    }

    internal fun paginas(): JSONArray {
        val atual = cfg ?: return JSONArray()
            .put(JSONObject().put("id", "principal").put("nome", "Principal"))
        var lista = atual.optJSONArray("paginas")
        if (lista == null || lista.length() == 0) {
            lista = JSONArray().put(
                JSONObject().put("id", "principal").put("nome", "Principal"))
            atual.put("paginas", lista)
        }
        return lista
    }

    internal fun atalhoPorId(id: String): JSONObject? {
        val lista = atalhos()
        for (i in 0 until lista.length()) {
            val a = lista.optJSONObject(i) ?: continue
            if (a.optString("id") == id) return a
        }
        return null
    }

    /** Garante que a aba atual existe; devolve o objeto dela. */
    internal fun paginaAtual(): JSONObject {
        val lista = paginas()
        for (i in 0 until lista.length()) {
            val pg = lista.optJSONObject(i) ?: continue
            if (pg.optString("id") == paginaAtualId) return pg
        }
        val primeira = lista.optJSONObject(0)
            ?: JSONObject().put("id", "principal").put("nome", "Principal")
        paginaAtualId = primeira.optString("id", "principal")
        return primeira
    }

    internal fun trocarPagina(id: String) {
        paginaAtualId = id
        prefs.edit().putString("paginaAtual", id).apply()
        desenharPainel(voltarAoTopo = true)
    }

    /** Cópia profunda da config (para desfazer local se salvar falhar). */
    internal fun copiaCfg(): JSONObject? =
        cfg?.let { JSONObject(it.toString()) }

    /** Remove um item de um JSONArray (reconstruindo, sem depender
     *  de JSONArray.remove, que nem toda versão do Android tem). */
    internal fun removerDoArray(lista: JSONArray, indice: Int): JSONArray {
        val nova = JSONArray()
        for (i in 0 until lista.length()) {
            if (i != indice) nova.put(lista.opt(i))
        }
        return nova
    }

    /**
     * Carrega estado + grade do PC. Sem rede: mantém a grade que já
     * está na tela (se houver), marca "sem conexão" e tenta
     * reconectar sozinho — inclusive achando o PC em IP novo.
     * 401: a credencial não vale mais (revogada) — volta para a
     * tela de conexão para parear de novo, sem apagar nada.
     */
    internal fun carregarPainel() {
        val geracao = ++geracaoPainel
        thread {
          try {
            val estado = requisicao("GET", "/api/estado", timeoutMs = 5000)
            val config = requisicao("GET", "/api/config", timeoutMs = 6000)
            runOnUiThread {
                if (geracao != geracaoPainel || telaAtual != Tela.PAINEL) {
                    return@runOnUiThread
                }
                if (config != null && config.codigo == 401) {
                    mostrarConexao("Este aparelho precisa parear de " +
                        "novo com o PC. Toque nele na lista abaixo.")
                    buscarNaRede()
                    return@runOnUiThread
                }
                val estadoJson = estado?.json()
                if (estadoJson != null) {
                    podeEditar = estadoJson.optBoolean("podeEditar", true)
                    nomePcAtual = estadoJson.optString("pcNome")
                        .ifBlank { nomePcAtual }
                    versaoPc = estadoJson.optString("versao")
                    if (nomePcAtual.isNotBlank()) {
                        prefs.edit().putString("nomePc", nomePcAtual).apply()
                    }
                }
                val configJson = config?.json()
                if (config != null && config.codigo in 200..299 &&
                    configJson != null) {
                    cfg = configJson
                    estadoConexao = "conectado"
                    ultimoCarregamento = System.currentTimeMillis()
                    paginaAtual()
                    desenharPainel()
                } else {
                    // PC dormindo, IP mudou ou Wi-Fi fora: a grade
                    // continua visível, o topo avisa e a reconexão
                    // automática procura o PC pareado na rede.
                    estadoConexao = "sem"
                    desenharPainel()
                    reconectarSilencioso()
                }
            }
          } catch (t: Throwable) {
            Log.e("Omn9", "Carregar painel falhou", t)
          }
        }
    }

    /**
     * Salva a config já modificada em memória. [backup] é a cópia de
     * antes da modificação: se o PC recusar ou não responder, a
     * grade volta ao que era e nada fica meio-salvo. O histórico de
     * desfazer mora no PC (cada salvamento guarda o anterior).
     */
    internal fun salvarCfg(
        backup: JSONObject?,
        silencioso: Boolean = false,
        aoTerminar: ((Boolean) -> Unit)? = null
    ) {
        val dados = cfg ?: return
        val dadosTexto = dados.toString()
        val geracao = geracaoPainel
        thread {
            val resposta = requisicao("POST", "/api/config",
                JSONObject(dadosTexto), timeoutMs = 8000)
            runOnUiThread {
                if (geracao != geracaoPainel || telaAtual != Tela.PAINEL) {
                    return@runOnUiThread
                }
                when {
                    resposta != null && resposta.codigo in 200..299 -> {
                        estadoConexao = "conectado"
                        ultimoCarregamento = System.currentTimeMillis()
                        if (!silencioso) aviso("Salvo")
                        desenharPainel()
                        aoTerminar?.invoke(true)
                    }
                    resposta != null && resposta.codigo == 403 -> {
                        if (backup != null && cfg?.toString() == dadosTexto) {
                            cfg = backup
                        }
                        aviso("Este aparelho só pode executar; editar " +
                            "foi bloqueado pelo dono do PC.", longo = true)
                        desenharPainel()
                        aoTerminar?.invoke(false)
                    }
                    resposta != null && resposta.codigo == 401 -> {
                        if (backup != null && cfg?.toString() == dadosTexto) {
                            cfg = backup
                        }
                        mostrarConexao("Este aparelho precisa parear " +
                            "de novo com o PC. Toque nele na lista.")
                        buscarNaRede()
                        aoTerminar?.invoke(false)
                    }
                    else -> {
                        if (backup != null && cfg?.toString() == dadosTexto) {
                            cfg = backup
                        }
                        estadoConexao = "sem"
                        aviso(resposta?.erro()
                            ?: "Sem conexão com o PC — nada foi alterado",
                            longo = true)
                        desenharPainel()
                        reconectarSilencioso()
                        aoTerminar?.invoke(false)
                    }
                }
            }
        }
    }

    /** Desfazer persistente do PC (histórico guardado no servidor). */
    internal fun desfazer() {
        val geracao = geracaoPainel
        thread {
            val resposta = requisicao("POST", "/api/desfazer",
                timeoutMs = 8000)
            runOnUiThread {
                if (geracao != geracaoPainel || telaAtual != Tela.PAINEL) {
                    return@runOnUiThread
                }
                val config = resposta?.json()?.optJSONObject("config")
                when {
                    resposta != null && resposta.codigo in 200..299 &&
                        config != null -> {
                        cfg = config
                        paginaAtual()
                        aviso("Desfeito")
                        desenharPainel()
                    }
                    resposta != null && resposta.codigo == 404 ->
                        aviso("Nada para desfazer")
                    resposta != null && resposta.codigo == 403 ->
                        aviso("Este aparelho não tem permissão de editar",
                            longo = true)
                    else -> {
                        estadoConexao = "sem"
                        aviso("Sem conexão com o PC — nada foi desfeito",
                            longo = true)
                        desenharPainel()
                        reconectarSilencioso()
                    }
                }
            }
        }
    }

    /**
     * Toque num atalho: vibra, confirma se for ação destrutiva
     * (desligar/reiniciar/…) e executa via API. O retorno visual é
     * a própria tecla; erro vira aviso e queda de rede liga a
     * reconexão automática.
     */
    internal fun executarAtalho(atalho: JSONObject) {
        val id = atalho.optString("id")
        if (id.isBlank()) return
        val funcao = if (atalho.optString("tipo") == "funcao")
            funcaoPorChave(atalho.optString("alvo")) else null
        if (funcao != null && funcao.perigo) {
            dialogoConfirmar(
                titulo = funcao.nome,
                mensagem = "Tem certeza? \"${atalho.optString("nome")}\" " +
                    "vai ${funcao.nome.lowercase()} o PC agora.",
                textoBotao = funcao.nome,
                perigo = true
            ) { executarAgora(id) }
            return
        }
        executarAgora(id)
    }

    private fun executarAgora(id: String) {
        vibrar(18)
        val geracao = geracaoPainel
        thread {
            val resposta = requisicao("POST",
                "/api/action/${Uri.encode(id)}", timeoutMs = 6000)
            runOnUiThread {
                if (geracao != geracaoPainel || telaAtual != Tela.PAINEL) {
                    return@runOnUiThread
                }
                when {
                    resposta != null && resposta.codigo in 200..299 -> {
                        if (estadoConexao != "conectado") {
                            estadoConexao = "conectado"
                            desenharPainel()
                        }
                    }
                    resposta != null && resposta.codigo == 401 -> {
                        mostrarConexao("Este aparelho precisa parear " +
                            "de novo com o PC. Toque nele na lista.")
                        buscarNaRede()
                    }
                    resposta != null -> aviso(
                        resposta.erro() ?: "Erro ao executar", longo = true)
                    else -> {
                        estadoConexao = "sem"
                        aviso("Sem conexão com o PC — o toque não foi " +
                            "executado", longo = true)
                        desenharPainel()
                        reconectarSilencioso()
                    }
                }
            }
        }
    }

    // ---------- conexão viva: batimento e reconexão ----------

    private val batimento = object : Runnable {
        override fun run() {
            if (telaAtual != Tela.PAINEL) return
            thread {
                val estado = requisicao("GET", "/api/estado",
                    timeoutMs = 4000)
                val pareado = estado?.json()?.optBoolean("pareado", false)
                    ?: false
                runOnUiThread {
                    if (telaAtual != Tela.PAINEL) return@runOnUiThread
                    if (pareado) {
                        if (estadoConexao != "conectado") {
                            // Voltou: recarrega a grade (pode ter
                            // mudado no PC enquanto estava fora).
                            carregarPainel()
                        }
                    } else if (estadoConexao == "conectado") {
                        estadoConexao = "sem"
                        desenharPainel()
                        reconectarSilencioso()
                    }
                    agendarBatimento()
                }
            }
        }
    }

    private fun agendarBatimento() {
        handler.removeCallbacks(batimento)
        if (telaAtual == Tela.PAINEL &&
            (!::fundoMare.isInitialized || fundoMare.ativo)) {
            handler.postDelayed(batimento, 15_000)
        }
    }

    private fun pararBatimento() {
        handler.removeCallbacks(batimento)
    }

    /**
     * Reconexão automática sem sair da grade: tenta o endereço
     * atual e, se o IP mudou, procura o PC pareado na rede
     * (descoberta UDP) e confere se a credencial guardada vale
     * nele. Repete a cada 20s enquanto o painel estiver aberto e
     * sem conexão. Nunca apaga credencial nem pede pareamento por
     * falha de rede.
     */
    internal fun reconectarSilencioso() {
        if (reconectando || telaAtual != Tela.PAINEL) return
        reconectando = true
        if (estadoConexao != "conectado") {
            estadoConexao = "reconectando"
            atualizarPontoConexao()
        }
        thread {
            var achou = false
            val atual = enderecoAtual
            if (atual != null && credencialVale(atual)) {
                achou = true
            } else {
                val nomeSalvo = prefTexto("nomePc", null)
                val candidatos = descobrirPcs()
                    .sortedByDescending { it.nome == nomeSalvo }
                for (pc in candidatos) {
                    if (credencialVale(pc.endereco)) {
                        runOnUiThread {
                            enderecoAtual = pc.endereco
                            nomePcAtual = pc.nome
                            prefs.edit()
                                .putString("endereco", pc.endereco)
                                .putString("nomePc", pc.nome)
                                .apply()
                        }
                        achou = true
                        break
                    }
                }
            }
            reconectando = false
            runOnUiThread {
                if (telaAtual != Tela.PAINEL) return@runOnUiThread
                if (achou) {
                    carregarPainel()
                } else {
                    estadoConexao = "sem"
                    desenharPainel()
                    handler.postDelayed({
                        if (telaAtual == Tela.PAINEL &&
                            estadoConexao != "conectado") {
                            reconectarSilencioso()
                        }
                    }, 20_000)
                }
            }
        }
    }

    /** Atualiza só o ponto de conexão do topo, sem redesenhar. */
    internal fun atualizarPontoConexao() {
        val ponto = pontoConexaoPainel ?: return
        ponto.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(when (estadoConexao) {
                "conectado" -> mare.verde
                "reconectando", "carregando" -> mare.ambar
                else -> mare.coral
            })
            setStroke(dp(1), mare.cartao)
        }
        ponto.contentDescription = when (estadoConexao) {
            "conectado" -> "Conectado ao PC"
            "reconectando", "carregando" -> "Reconectando ao PC"
            else -> "Sem conexão com o PC"
        }
    }

    // ---------- diálogos na identidade Maré baixa ----------

    /**
     * Diálogo-folha: cartão-seixo sólido, título serifado, conteúdo
     * rolável e botões da maré. Recolore com a fase (etiqueta
     * "dialogo", limpa ao fechar) e cabe em celular e tablet.
     */
    internal fun dialogoFolha(
        rotuloDialogo: String?,
        titulo: String,
        conteudo: () -> View,
        textoPositivo: String? = null,
        aoPositivo: (() -> Unit)? = null,
        textoNegativo: String? = "Fechar",
        aoNegativo: (() -> Unit)? = null,
        aoFechar: (() -> Unit)? = null
    ): AlertDialog {
        val minhaGeracao = ++geracaoDialogo
        limparRecolorirPrefixo("dialogo")
        val tagAnterior = tagRecolorirAtual
        tagRecolorirAtual = "dialogo"
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(8))
        }
        if (rotuloDialogo != null) coluna.addView(rotulo(rotuloDialogo))
        coluna.addView(texto(23f, { it.tinta }, serifada = true,
            negrito = true).apply {
            text = titulo
            setLineSpacing(0f, 1.12f)
        }.also { margem(it, if (rotuloDialogo != null) 7 else 0) })
        val rolagemConteudo = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(conteudo())
        }
        margem(rolagemConteudo, 14)
        coluna.addView(rolagemConteudo)
        tagRecolorirAtual = tagAnterior

        val construtor = AlertDialog.Builder(this).setView(coluna)
        if (textoPositivo != null) {
            construtor.setPositiveButton(textoPositivo) { _, _ ->
                aoPositivo?.invoke()
            }
        }
        if (textoNegativo != null) {
            construtor.setNegativeButton(textoNegativo) { _, _ ->
                aoNegativo?.invoke()
            }
        }
        val dialogo = construtor.create()
        dialogo.setOnShowListener {
          runCatching {
            dialogo.window?.setBackgroundDrawable(
                formaSeixo(30).apply {
                    setColor(mare.cartao)
                    setStroke(dp(1), mare.borda)
                })
            // Largura confortável: quase toda no celular, contida
            // no tablet; altura no máximo 88% da janela.
            val largura = minOf(dp(560),
                (larguraDp() * resources.displayMetrics.density * 0.94f)
                    .toInt())
            val alturaMax = (alturaDp() *
                resources.displayMetrics.density * 0.88f).toInt()
            dialogo.window?.setLayout(largura,
                WindowManager.LayoutParams.WRAP_CONTENT)
            if (coluna.height > alturaMax) {
                dialogo.window?.setLayout(largura, alturaMax)
            }
            dialogo.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                minHeight = dp(48)
                setTextColor(mare.verde)
                typeface = Typeface.create("sans-serif-medium",
                    Typeface.BOLD)
                isAllCaps = false
            }
            dialogo.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
                minHeight = dp(48)
                setTextColor(mare.suave)
                isAllCaps = false
            }
          }.onFailure { Log.e("Omn9", "Mostrar dialogo falhou", it) }
        }
        dialogoAtual = dialogo
        dialogo.setOnDismissListener {
          runCatching {
            if (dialogoAtual === dialogo) dialogoAtual = null
            // Só limpa se nenhum diálogo mais novo abriu no lugar
            // (o aviso de fechamento chega depois, via Handler).
            if (geracaoDialogo == minhaGeracao) {
                limparRecolorirPrefixo("dialogo")
            }
            aoFechar?.invoke()
          }
        }
        dialogo.show()
        return dialogo
    }

    /** Confirmação simples (mesma folha). */
    internal fun dialogoConfirmar(
        titulo: String,
        mensagem: String,
        textoBotao: String,
        perigo: Boolean = false,
        aoConfirmar: () -> Unit
    ) {
        dialogoFolha(
            rotuloDialogo = if (perigo) "CONFIRMAR" else null,
            titulo = titulo,
            conteudo = {
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(texto(14.5f, { it.suave }).apply {
                        text = mensagem
                        setLineSpacing(0f, 1.35f)
                    })
                }
            },
            textoPositivo = textoBotao,
            aoPositivo = aoConfirmar,
            textoNegativo = "Cancelar")
    }

    /** Diálogo de um campo de texto (renomear, nova página…). */
    internal fun dialogoTexto(
        titulo: String,
        rotuloCampo: String,
        valorInicial: String,
        textoBotao: String,
        aoConfirmar: (String) -> Unit
    ) {
        lateinit var campoTexto: EditText
        lateinit var dialogo: AlertDialog
        dialogo = dialogoFolha(
            rotuloDialogo = null,
            titulo = titulo,
            conteudo = {
                val conteudo = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                conteudo.addView(texto(12.5f, { it.suave },
                    negrito = true).apply { text = rotuloCampo })
                campoTexto = campo(rotuloCampo, false, uri = false,
                    capitalizar = true)
                campoTexto.setText(valorInicial)
                campoTexto.setSelection(campoTexto.text.length)
                margem(campoTexto, 7)
                conteudo.addView(campoTexto)
                conteudo
            },
            textoPositivo = textoBotao,
            aoPositivo = {
                val valor = campoTexto.text.toString().trim()
                if (valor.isNotBlank()) aoConfirmar(valor)
            },
            textoNegativo = "Cancelar")
        campoTexto.setOnEditorActionListener { _, acao, _ ->
            if (acao == EditorInfo.IME_ACTION_DONE) {
                val valor = campoTexto.text.toString().trim()
                if (valor.isNotBlank()) {
                    dialogo.dismiss()
                    aoConfirmar(valor)
                }
                true
            } else false
        }
        campoTexto.post {
            campoTexto.requestFocus()
            val teclado = getSystemService(Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            teclado.showSoftInput(campoTexto,
                android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Diálogo de aviso/atualização com placa do logo. */
    private fun dialogoMare(
        rotuloDialogo: String,
        titulo: String,
        mensagem: String,
        positivo: String,
        negativo: String,
        aoPositivo: () -> Unit,
        aoNegativo: (() -> Unit)? = null
    ) {
        if (isFinishing || isDestroyed) return
        dialogoFolha(
            rotuloDialogo = rotuloDialogo,
            titulo = titulo,
            conteudo = {
                val conteudo = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                conteudo.addView(placaLogo(124))
                conteudo.addView(texto(14.5f, { it.suave }).apply {
                    text = mensagem
                    setLineSpacing(0f, 1.35f)
                }.also { margem(it, 16) })
                conteudo
            },
            textoPositivo = positivo,
            aoPositivo = aoPositivo,
            textoNegativo = negativo,
            aoNegativo = aoNegativo)
    }

    // ---------- atualização automática (por cima, preservando tudo) ----------

    private fun partesVersao(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .split(".").map { it.toIntOrNull() ?: 0 }

    private fun versaoMaisNova(nova: String, atual: String): Boolean {
        val a = partesVersao(nova) + listOf(0, 0, 0)
        val b = partesVersao(atual) + listOf(0, 0, 0)
        for (i in 0..2) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return false
    }

    /** Consulta as Releases do GitHub; sem internet, falha em silêncio. */
    internal fun verificarAtualizacao(manual: Boolean) {
        prefs.edit().putLong("ultimaVerificacaoAtualizacao",
            System.currentTimeMillis()).apply()
        thread {
            try {
                val conexao = URL(
                    "https://api.github.com/repos/EduAlv12/omn9/releases/latest"
                ).openConnection() as HttpURLConnection
                conexao.connectTimeout = 8000
                conexao.readTimeout = 8000
                conexao.setRequestProperty("User-Agent", "Omn9-Android")
                conexao.setRequestProperty("Accept", "application/vnd.github+json")
                val texto = conexao.inputStream.bufferedReader().readText()
                val dados = JSONObject(texto)
                val versao = dados.optString("tag_name")
                    .removePrefix("v").removePrefix("V")
                var urlApk: String? = null
                val assets = dados.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        if (asset.optString("name") == "Omn9.apk") {
                            urlApk = asset.optString("browser_download_url")
                        }
                    }
                }
                val atual = versaoAtualApp().ifBlank { "0" }
                handler.post {
                    when {
                        versao.isEmpty() || urlApk.isNullOrEmpty() -> {
                            if (manual) aviso(
                                "Não consegui verificar agora.")
                        }
                        versaoMaisNova(versao, atual) -> {
                            if (manual || prefTexto(
                                    "versaoSilenciada", null) != versao) {
                                runCatching { mostrarDialogoAtualizacao(versao, urlApk) }
                            }
                        }
                        manual -> aviso(
                            "Você já está na versão mais recente ($atual).")
                    }
                }
            } catch (t: Throwable) {
                Log.e("Omn9", "Verificar atualizacao falhou", t)
                if (manual) handler.post {
                    runCatching {
                        aviso("Não consegui verificar. Confira a internet.")
                    }
                }
            }
        }
    }

    private fun mostrarDialogoAtualizacao(versao: String, urlApk: String) {
        dialogoMare(
            rotuloDialogo = "ATUALIZAÇÃO POR CIMA",
            titulo = "Nova versão do Omn9",
            mensagem = "A versão $versao está disponível. Ela " +
                "atualiza por cima, sem desinstalar — atalhos e " +
                "pareamento ficam, e tudo que já está configurado " +
                "continua.",
            positivo = "Atualizar agora",
            negativo = "Depois",
            aoPositivo = { baixarEInstalarAtualizacao(urlApk) },
            aoNegativo = {
                prefs.edit().putString("versaoSilenciada", versao).apply()
            })
    }

    /** Baixa o APK e abre o instalador do sistema (ele confirma). */
    private fun baixarEInstalarAtualizacao(urlApk: String) {
        aviso("Baixando atualização…")
        thread {
            try {
                val pasta = File(cacheDir, "atualizacoes").apply { mkdirs() }
                val arquivo = File(pasta, "Omn9.apk")
                val conexao = URL(urlApk).openConnection()
                    as HttpURLConnection
                conexao.connectTimeout = 15000
                conexao.readTimeout = 60000
                conexao.setRequestProperty("User-Agent", "Omn9-Android")
                conexao.inputStream.use { entrada ->
                    arquivo.outputStream().use { saida ->
                        entrada.copyTo(saida, 256 * 1024)
                    }
                }
                if (arquivo.length() < 100 * 1024) {
                    throw IllegalStateException("arquivo pequeno demais")
                }
                // Confere que é o Omn9 e versão mais nova antes de
                // chamar o instalador: atualiza por cima, nunca vira
                // outro aplicativo instalado.
                val info = packageManager.getPackageArchiveInfo(
                    arquivo.absolutePath, 0)
                    ?: throw IllegalStateException("apk inválido")
                if (info.packageName != packageName) {
                    throw IllegalStateException("pacote diferente")
                }
                val codigoNovo = if (Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.P) info.longVersionCode
                    else @Suppress("DEPRECATION") info.versionCode.toLong()
                if (codigoNovo <= codigoVersao(packageName)) {
                    throw IllegalStateException("versão não é mais nova")
                }
                handler.post { abrirInstalador(arquivo) }
            } catch (e: Exception) {
                handler.post {
                    aviso("Não consegui baixar a atualização. " +
                        "Tente de novo com internet estável.", longo = true)
                }
            }
        }
    }

    private fun abrirInstalador(arquivo: File) {
        // Android 8+: o usuário precisa permitir "instalar apps
        // desconhecidos" para o Omn9; sem isso, orienta e abre a tela.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            dialogoMare(
                rotuloDialogo = "PERMISSÃO DO ANDROID",
                titulo = "Permitir a instalação",
                mensagem = "Para atualizar por cima, sem " +
                    "desinstalar, o Android pede uma permissão: " +
                    "permita ao Omn9 instalar atualizações e toque " +
                    "em Verificar atualizações de novo. Atalhos e " +
                    "pareamento ficam.",
                positivo = "Abrir permissão",
                negativo = "Agora não",
                aoPositivo = {
                    try {
                        startActivity(Intent(
                            android.provider.Settings
                                .ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")))
                    } catch (e: Exception) {
                        aviso("Abra Configurações → Apps → Omn9 → " +
                            "Instalar apps desconhecidos.", longo = true)
                    }
                })
            return
        }
        try {
            val uri = ProvedorAtualizacao.uriPara(arquivo)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri,
                    "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            aviso("Não consegui abrir o instalador. Toque em " +
                "Verificar atualizações de novo — " +
                "atalhos e pareamento ficam.", longo = true)
        }
    }

    // ---------- caminho 1: QR code ----------

    private fun escanearQr() {
        if (checkSelfPermission(Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 42)
            return
        }
        abrirScanner()
    }

    private fun abrirScanner() {
        IntentIntegrator(this)
            .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            .setPrompt("Aponte para o QR code do Omn9 no PC")
            .setBeepEnabled(false)
            .setOrientationLocked(false)
            .initiateScan()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 42) return
        if (grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            abrirScanner()
        } else {
            status.text = "Sem a câmera não dá para escanear. " +
                "Toque no seu PC na lista ou digite o código."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val resultado = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (resultado == null) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        val conteudo = resultado.contents
        if (conteudo.isNullOrBlank()) {
            status.text = "Escaneamento cancelado. Quando quiser, tente de novo."
            return
        }
        tratarQr(conteudo.trim())
    }

    /** QR do PC: http://IP:8199/?parear=123456 — pareia pelo app. */
    private fun tratarQr(conteudo: String) {
        val uri = runCatching { Uri.parse(conteudo) }.getOrNull()
        val host = uri?.host
        if (uri == null || host.isNullOrBlank() ||
            (uri.scheme != "http" && uri.scheme != "https")) {
            status.text = "Esse QR não é do Omn9. Escaneie o que " +
                "aparece na janela do PC."
            return
        }
        val porta = if (uri.port > 0) uri.port else 8199
        val endereco = "${uri.scheme}://$host:$porta"
        val codigo = uri.getQueryParameter("parear")
        when {
            !codigo.isNullOrBlank() -> parear(endereco, codigo)
            credencial().isNotEmpty() -> abrirPainel(endereco)
            else -> {
                // QR sem código e sem pareamento guardado: preenche
                // o endereço e deixa a pessoa tocar no PC (aprovação
                // no computador) ou digitar o código de 6 dígitos.
                campoEndereco.setText("$host:$porta")
                status.text = "Achei o endereço do PC. Toque nele na " +
                    "lista para pedir conexão, ou digite o código " +
                    "de 6 dígitos em Outras formas de conectar."
                buscarNaRede()
            }
        }
    }

    // ---------- caminho 2: buscar na rede ----------

    internal data class PcAchado(val nome: String, val endereco: String)

    /**
     * Descoberta UDP (bloqueante, chamar em thread): pergunta
     * "OMN9-DESCOBRIR" em broadcast e coleta as respostas por até
     * 3s — pode haver mais de um PC com Omn9 na rede.
     */
    internal fun descobrirPcs(): List<PcAchado> {
        val achados = linkedMapOf<String, PcAchado>()
        var lock: WifiManager.MulticastLock? = null
        try {
            val wifi = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            lock = wifi.createMulticastLock("omn9-descoberta")
            lock.setReferenceCounted(false); lock.acquire()
            DatagramSocket().use { sock ->
                sock.broadcast = true
                val msg = "OMN9-DESCOBRIR".toByteArray()
                val destinos = listOf("255.255.255.255", broadcastDaRede())
                for (destino in destinos.filterNotNull().distinct()) {
                    runCatching {
                        sock.send(DatagramPacket(msg, msg.size,
                            InetAddress.getByName(destino), 8198))
                    }
                }
                val limite = System.currentTimeMillis() + 3000
                while (System.currentTimeMillis() < limite) {
                    sock.soTimeout = (limite - System.currentTimeMillis())
                        .toInt().coerceAtLeast(1)
                    val buf = ByteArray(1024)
                    val resposta = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(resposta)
                    } catch (e: Exception) {
                        break
                    }
                    runCatching {
                        val json = JSONObject(
                            String(resposta.data, 0, resposta.length))
                        if (json.optString("app") == "Omn9") {
                            val porta = json.optInt("porta", 8199)
                            val endereco =
                                "http://${resposta.address.hostAddress}:$porta"
                            achados[endereco] = PcAchado(
                                json.optString("nome").ifBlank { "PC" },
                                endereco)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            // Sem resposta (ou sem Wi-Fi): lista vazia, quem chamou
            // avisa. Nunca derruba o app (2.0.2).
            Log.e("Omn9", "Descoberta de PCs falhou", t)
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
        return achados.values.toList()
    }

    private fun buscarNaRede() {
        if (buscando) return
        buscando = true
        status.text = "Buscando PCs na rede…"
        listaPcs.removeAllViews()
        for (i in 0..1) {
            val esqueleto = esqueletoPc()
            (esqueleto.layoutParams as LinearLayout.LayoutParams)
                .topMargin = dp(10)
            listaPcs.addView(esqueleto)
        }
        thread {
          try {
            val lista = descobrirPcs()
            buscando = false
            runOnUiThread {
              runCatching {
                if (telaAtual != Tela.CONEXAO) return@runOnUiThread
                listaPcs.removeAllViews()
                if (lista.isEmpty()) {
                    status.text = "Nenhum PC encontrado. Confira, " +
                        "nesta ordem: 1) o Omn9 está aberto no PC " +
                        "(ícone perto do relógio); 2) este aparelho " +
                        "está no mesmo Wi-Fi do PC. Depois toque em " +
                        "Buscar de novo."
                } else {
                    status.text = if (lista.size == 1)
                        "Um computador na rede — toque para conectar:"
                    else "${lista.size} computadores na rede — " +
                        "toque para conectar:"
                    for (pc in lista) {
                        val cartao = cartaoPc(pc)
                        margem(cartao, 10)
                        listaPcs.addView(cartao)
                    }
                }
              }.onFailure { Log.e("Omn9", "Mostrar PCs falhou", it) }
            }
          } catch (t: Throwable) {
            buscando = false
            Log.e("Omn9", "Buscar na rede falhou", t)
          }
        }
    }

    /** A credencial guardada ainda vale neste PC? (IP pode ter mudado) */
    internal fun credencialVale(endereco: String): Boolean {
        if (credencial().isEmpty()) return false
        val estado = requisicao("GET", "/api/estado", timeoutMs = 4000,
            base = endereco)
        return estado != null && estado.codigo in 200..299 &&
            (estado.json()?.optBoolean("pareado", false) ?: false)
    }

    private fun tocarPc(pc: PcAchado) {
        if (credencial().isEmpty()) {
            prefs.edit().putString("nomePc", pc.nome).apply()
            solicitarConexao(pc)
            return
        }
        // Já pareado: reaproveita a credencial mesmo se o endereço
        // mudou. Só pede aprovação de novo se ela não valer mais
        // (ex.: aparelho revogado no PC) — nunca por falha de rede
        // nem por atualização do aplicativo.
        status.text = "Reconectando a ${pc.nome}…"
        thread {
            val vale = credencialVale(pc.endereco)
            runOnUiThread {
                prefs.edit().putString("nomePc", pc.nome).apply()
                nomePcAtual = pc.nome
                if (vale) abrirPainel(pc.endereco)
                else solicitarConexao(pc)
            }
        }
    }

    // ---------- caminho principal: pedir e aprovar no PC ----------

    private fun postJson(endereco: String, rota: String,
                         corpo: JSONObject): Pair<Int, JSONObject?> {
        val resposta = requisicao("POST", rota, corpo, timeoutMs = 5000,
            base = endereco)
            ?: return -1 to null
        return resposta.codigo to resposta.json()
    }

    private fun solicitarConexao(pc: PcAchado) {
        val geracao = ++solicitacaoGeracao
        val nonce = UUID.randomUUID().toString() + "-omn9"
        status.text = "Pedindo conexão para ${pc.nome}…"
        thread {
            var id: String? = null
            var conferencia = ""
            var erro: String? = null
            val (codigoHttp, json) = postJson(
                pc.endereco, "/api/pareamento/solicitar",
                JSONObject().put("nome", nomeAparelho())
                    .put("nonce", nonce))
            when {
                codigoHttp in 200..299 -> {
                    id = json?.optString("id")?.takeIf { it.isNotBlank() }
                    conferencia = json?.optString("conferencia") ?: ""
                    if (id == null) erro = "Resposta inesperada do PC."
                }
                codigoHttp == -1 -> erro = "Sem resposta do PC. " +
                    "Confira o Wi-Fi e se o Omn9 está aberto nele."
                else -> erro = json?.optString("erro")
                    ?.takeIf { it.isNotBlank() }
                    ?: "Não deu para pedir conexão."
            }
            val idFinal = id
            val erroFinal = erro
            runOnUiThread {
                if (geracao != solicitacaoGeracao) return@runOnUiThread
                if (idFinal == null) {
                    status.text = erroFinal ?: "Não deu para pedir conexão."
                    return@runOnUiThread
                }
                solicitacaoAtual = Triple(pc.endereco, idFinal, nonce)
                mostrarAguardando()
                aguardandoTitulo.text = "Aguardando aprovação em ${pc.nome}"
                aguardandoCodigo.text = conferencia
                animarPontos(geracao, 0)
                acompanharSolicitacao(pc, idFinal, nonce, geracao,
                    System.currentTimeMillis() + 130_000)
            }
        }
    }

    private fun animarPontos(geracao: Int, passo: Int) {
        if (geracao != solicitacaoGeracao ||
            telaAguardando.visibility != View.VISIBLE) return
        aguardandoPontos.text = "Aguardando aprovação"
        for ((i, ponto) in pontosAguardando.withIndex()) {
            val ativo = i == passo % 3
            ponto.animate()
                .scaleX(if (ativo) 1.55f else 1f)
                .scaleY(if (ativo) 1.55f else 1f)
                .alpha(if (ativo) 1f else 0.45f)
                .translationY(if (ativo) dp(-4).toFloat() else 0f)
                .setDuration(300)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        handler.postDelayed({ animarPontos(geracao, passo + 1) }, 420)
    }

    private fun acompanharSolicitacao(pc: PcAchado, id: String,
                                      nonce: String, geracao: Int,
                                      limite: Long) {
        thread {
            var estado = "pendente"
            var credencialNova: String? = null
            val (_, json) = postJson(
                pc.endereco, "/api/pareamento/status",
                JSONObject().put("id", id).put("nonce", nonce))
            if (json != null) {
                estado = json.optString("estado").ifBlank { "pendente" }
                credencialNova = json.optString("credencial")
                    .takeIf { it.isNotBlank() }
            }
            // Falha passageira de rede: continua tentando.
            val estadoFinal = estado
            val credencialFinal = credencialNova
            runOnUiThread {
                if (geracao != solicitacaoGeracao) return@runOnUiThread
                when {
                    estadoFinal == "aprovado" && credencialFinal != null -> {
                        prefs.edit()
                            .putString("credencial", credencialFinal)
                            .putString("endereco", pc.endereco)
                            .putString("nomePc", pc.nome)
                            .apply()
                        nomePcAtual = pc.nome
                        aviso("Aparelho conectado ✓")
                        abrirPainel(pc.endereco)
                    }
                    estadoFinal == "recusado" -> {
                        mostrarConexao("Conexão recusada no PC. " +
                            "Toque no computador para tentar de novo.")
                        buscarNaRede()
                    }
                    estadoFinal == "expirado" ||
                        System.currentTimeMillis() > limite -> {
                        mostrarConexao("O pedido expirou. Toque no " +
                            "computador para tentar de novo.")
                        buscarNaRede()
                    }
                    else -> handler.postDelayed({
                        if (geracao == solicitacaoGeracao) {
                            acompanharSolicitacao(pc, id, nonce, geracao,
                                limite)
                        }
                    }, 1500)
                }
            }
        }
    }

    private fun cancelarSolicitacao() {
        solicitacaoGeracao++
        val atual = solicitacaoAtual
        solicitacaoAtual = null
        if (atual != null) {
            thread {
                runCatching {
                    postJson(atual.first, "/api/pareamento/cancelar",
                        JSONObject().put("id", atual.second)
                            .put("nonce", atual.third))
                }
            }
        }
        mostrarConexao(null)
        buscarNaRede()
    }

    private fun broadcastDaRede(): String? {
        return try {
            val wifi = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION") val dhcp = wifi.dhcpInfo ?: return null
            val broadcast = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
            val bytes = ByteArray(4) { i -> (broadcast shr (i * 8)).toByte() }
            InetAddress.getByAddress(bytes).hostAddress
        } catch (e: Exception) {
            null
        }
    }

    // ---------- caminho 3: código digitado ----------

    private fun conectarComCodigo() {
        var endereco = campoEndereco.text.toString().trim()
            .removePrefix("http://").removePrefix("https://")
            .trimEnd('/')
        val codigo = campoCodigo.text.toString().trim()
        if (endereco.isBlank()) {
            status.text = "Digite o endereço do PC na rede (o IP " +
                "dele — aparece no botão Aparelhos do painel, no " +
                "PC) ou toque em Buscar de novo."
            return
        }
        if (!endereco.contains(":")) endereco += ":8199"
        if (codigo.length != 6 || !codigo.all { it.isDigit() }) {
            status.text = "O código tem 6 dígitos, só números."
            return
        }
        parear("http://$endereco", codigo)
    }

    /** Pareia pelo app e guarda a credencial; depois abre a grade. */
    private fun parear(endereco: String, codigo: String) {
        status.text = "Pareando com o PC…"
        thread {
            val (codigoHttp, json) = postJson(
                endereco, "/api/pareamento/confirmar",
                JSONObject().put("codigo", codigo)
                    .put("nome", nomeAparelho()))
            val credencialNova = if (codigoHttp in 200..299)
                json?.optString("credencial")?.takeIf { it.isNotBlank() }
            else null
            val erro = when {
                credencialNova != null -> null
                codigoHttp == -1 -> "Sem resposta do PC nesse " +
                    "endereço. Confira o endereço, o Wi-Fi e se o " +
                    "Omn9 está aberto."
                codigoHttp in 200..299 -> "Resposta inesperada do PC."
                else -> json?.optString("erro")?.takeIf { it.isNotBlank() }
                    ?: "Não deu para parear (código $codigoHttp)."
            }
            runOnUiThread {
                if (credencialNova != null) {
                    prefs.edit()
                        .putString("credencial", credencialNova)
                        .putString("endereco", endereco)
                        .apply()
                    aviso("Aparelho pareado ✓")
                    abrirPainel(endereco)
                } else {
                    status.text = erro ?: "Não deu para parear."
                }
            }
        }
    }

    private fun nomeAparelho(): String {
        val modelo = Build.MODEL?.trim().orEmpty()
        return if (modelo.isBlank()) "Aparelho Android" else modelo
    }

    // ---------- ciclo de vida / sistema ----------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            telaAtual == Tela.AGUARDANDO -> cancelarSolicitacao()
            telaAtual == Tela.PAINEL && mostrandoConfig -> {
                mostrandoConfig = false
                desenharPainel()
            }
            telaAtual == Tela.PAINEL && modoEdicao -> {
                modoEdicao = false
                desenharPainel()
            }
            telaAtual == Tela.CONEXAO &&
                !prefTexto("endereco", null).isNullOrBlank() &&
                credencial().isNotBlank() ->
                abrirPainel(prefTexto("endereco", "") ?: "")
            else -> super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching { aoRetomar() }
            .onFailure { Log.e("Omn9", "onResume falhou", it) }
    }

    private fun aoRetomar() {
        runCatching { pulsoStatus?.resume() }
        aplicarMareSeMudou()
        agendarViradaDaMare()
        if (::fundoMare.isInitialized) {
            fundoMare.ativo = true
            fundoMare.retomar()
        }
        val ultima = prefLongo("ultimaVerificacaoAtualizacao", 0)
        if (System.currentTimeMillis() - ultima > 6 * 60 * 60 * 1000L) {
            verificarAtualizacao(manual = false)
        }
        if (telaAtual == Tela.PAINEL) {
            agendarBatimento()
            // Voltou ao app: maré conferida acima e grade fresca se
            // a última leitura já tem um tempinho (ou se caiu).
            if (estadoConexao != "conectado" ||
                System.currentTimeMillis() - ultimoCarregamento > 20_000) {
                carregarPainel()
            }
        }
    }

    override fun onPause() {
        runCatching {
            pararBatimento()
            pulsoStatus?.pause()
            if (::fundoMare.isInitialized) fundoMare.ativo = false
        }
        super.onPause()
    }

    /** Girar o aparelho não recria a tela (configChanges): margens
     *  e grade são recalculadas para a nova proporção, sem perder
     *  pareamento, aba atual, modo de edição nem posição. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        runCatching { aoMudarConfiguracao() }
            .onFailure { Log.e("Omn9", "Girar falhou", it) }
    }

    private fun aoMudarConfiguracao() {
        aplicarMareSeMudou()
        agendarViradaDaMare()
        if (::colunaConexao.isInitialized) {
            colunaConexao.setPadding(dp(margemLateral()), dp(38),
                dp(margemLateral()), dp(52))
        }
        if (::colunaAguardando.isInitialized) {
            colunaAguardando.setPadding(dp(margemLateral()), dp(38),
                dp(margemLateral()), dp(52))
        }
        if (telaAtual == Tela.PAINEL) desenharPainel()
        telaCheia()
    }

    override fun onDestroy() {
        pulsoStatus?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) runCatching { telaCheia() }
    }

    @Suppress("DEPRECATION")
    private fun telaCheia() {
        var flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        if (!mare.escuro) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }
}
