package br.omn9.app

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.integration.android.IntentIntegrator
import androidx.core.content.FileProvider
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
 * Omn9 Android: aplicativo de verdade, nao so o site.
 *
 * Ao abrir sem PC pareado, busca o PC na rede sozinho (descoberta
 * UDP) e lista pelo nome: tocar num PC envia o pedido de conexao e o
 * dono aprova na janela do computador, conferindo um codigo de 4
 * digitos igual nos dois lados -- sem digitar nada. QR code (camera,
 * ZXing) e codigo de 6 digitos ficam em "Outras formas de conectar".
 * A credencial fica no SharedPreferences.
 * Pareado, abre o painel em tela cheia; nas proximas aberturas vai
 * direto ao painel, com botao discreto "Trocar PC" e volta automatica
 * para a tela de conexao se o PC nao responder (sem erro feio de
 * WebView).
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var raiz: FrameLayout
    private lateinit var telaConexao: ScrollView
    private lateinit var btnTrocarPc: Button
    private lateinit var status: TextView
    private lateinit var listaPcs: LinearLayout
    private lateinit var campoEndereco: EditText
    private lateinit var campoCodigo: EditText
    private lateinit var secaoOutrasFormas: LinearLayout
    private lateinit var telaAguardando: ScrollView
    private lateinit var aguardandoTitulo: TextView
    private lateinit var aguardandoCodigo: TextView
    private lateinit var aguardandoPontos: TextView
    private lateinit var fundoMare: FundoMareView
    private lateinit var colunaConexao: LinearLayout
    private lateinit var colunaAguardando: LinearLayout
    private lateinit var pontoStatus: View
    private val selosMare = mutableListOf<TextView>()
    private val pontosAguardando = mutableListOf<View>()
    private val recolorir = mutableListOf<() -> Unit>()
    private var pulsoStatus: ValueAnimator? = null
    private var mare: Mare = mareDoDia()
    @Volatile private var solicitacaoGeracao = 0
    private var solicitacaoAtual: Triple<String, String, String>? = null
    internal val prefs by lazy { getSharedPreferences("omn9", Context.MODE_PRIVATE) }
    @Volatile private var buscando = false
    private var mostrandoPainel = false
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tela acesa enquanto o painel esta aberto (controle de sofa).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Ponte(this), "Omn9Android")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView?, request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                // PC dormindo/IP mudou: tela de conexao bonita, sem o
                // erro padrao do WebView, ja buscando na rede.
                if (request?.isForMainFrame == true && mostrandoPainel) {
                    // IP mudou ou PC reiniciou (ex.: apos atualizar):
                    // procura o PC pareado na rede e reconecta sozinho,
                    // sem apagar credencial nem pedir pareamento de novo.
                    mostrarConexao("Reconectando ao seu PC…")
                    buscarNaRede(reconectar = true)
                }
            }
        }

        telaConexao = montarTelaConexao()
        telaAguardando = montarTelaAguardando()
        fundoMare = FundoMareView(this)
        btnTrocarPc = Button(this).apply {
            text = "⇄  Trocar PC"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isAllCaps = false
            setPadding(dp(16), dp(7), dp(16), dp(7))
            minHeight = dp(40)
            aoRecolorir {
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(comAlfa(mare.cartao, 238))
                    setStroke(dp(1), mare.coral)
                }
                setTextColor(mare.tinta)
            }
            toque(this)
            setOnClickListener { mostrarConexao("Seu pareamento continua guardado. Toque no seu PC para reconectar, ou em outro para trocar."); buscarNaRede() }
        }
        raiz = FrameLayout(this)
        raiz.addView(fundoMare, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(web, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaConexao, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaAguardando, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        telaAguardando.visibility = View.GONE
        val paramsTrocar = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END)
        paramsTrocar.setMargins(0, 0, dp(10), dp(10))
        raiz.addView(btnTrocarPc, paramsTrocar)
        setContentView(raiz)
        aplicarMare()
        telaCheia()

        verificarAtualizacao(manual = false)
        val endereco = prefs.getString("endereco", null)
        val credencial = prefs.getString("credencial", "") ?: ""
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
    // Areia quente, tinta marrom, verde-água, coral e âmbar. A luz da
    // tela acompanha a maré do dia pelo horário local (madrugada,
    // manhã, tarde, entardecer, noite): fundo, sol/lua, ondas e
    // superfícies mudam de forma sutil, sempre com contraste legível.
    // O logo 9-onda mora numa placa de areia clara (como uma concha),
    // para a tinta marrom dele ler bem em qualquer fase.

    private data class Mare(
        val nome: String,
        val frase: String,
        val ceuTopo: Int,
        val ceuMeio: Int,
        val areia: Int,
        val tinta: Int,
        val suave: Int,
        val verde: Int,
        val verdeProfundo: Int,
        val coral: Int,
        val ambar: Int,
        val cartao: Int,
        val cartaoSuave: Int,
        val borda: Int,
        val luz: Int,
        val escuro: Boolean
    )

    private fun cor(hex: String): Int = Color.parseColor(hex)

    private fun comAlfa(corBase: Int, alfa: Int): Int =
        Color.argb(alfa, Color.red(corBase), Color.green(corBase),
            Color.blue(corBase))

    private fun mareDoDia(): Mare {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hora) {
            in 0..4 -> Mare(
                nome = "madrugada", frase = "maré recolhida, luz de lua",
                ceuTopo = cor("#102E2E"), ceuMeio = cor("#1D4542"),
                areia = cor("#2C3A33"), tinta = cor("#FFF1DC"),
                suave = cor("#D8C3A5"), verde = cor("#7FC8BC"),
                verdeProfundo = cor("#2E6B64"), coral = cor("#F2A07E"),
                ambar = cor("#E9B44C"), cartao = cor("#1E3D3A"),
                cartaoSuave = cor("#274843"), borda = cor("#3E6B62"),
                luz = cor("#F7E7C3"), escuro = true)
            in 5..10 -> Mare(
                nome = "manhã", frase = "areia clara, água mansa",
                ceuTopo = cor("#FDEBD2"), ceuMeio = cor("#F9E0BE"),
                areia = cor("#F3D3AC"), tinta = cor("#4C2A18"),
                suave = cor("#7A5C48"), verde = cor("#35706A"),
                verdeProfundo = cor("#214F4E"), coral = cor("#E8835F"),
                ambar = cor("#D99A2B"), cartao = cor("#FFF8EC"),
                cartaoSuave = cor("#FBEEDC"), borda = cor("#D9B98F"),
                luz = cor("#FFD98A"), escuro = false)
            in 11..16 -> Mare(
                nome = "tarde", frase = "sol alto sobre a areia",
                ceuTopo = cor("#FFF0D6"), ceuMeio = cor("#F8DCB4"),
                areia = cor("#EFC99B"), tinta = cor("#4C2A18"),
                suave = cor("#7A5C48"), verde = cor("#2E6B64"),
                verdeProfundo = cor("#1E4A47"), coral = cor("#E67A52"),
                ambar = cor("#C98A1F"), cartao = cor("#FFFAF0"),
                cartaoSuave = cor("#FBEEDC"), borda = cor("#D9B98F"),
                luz = cor("#FFC65C"), escuro = false)
            in 17..18 -> Mare(
                nome = "entardecer", frase = "o céu tinge a água de coral",
                ceuTopo = cor("#FBD9B8"), ceuMeio = cor("#F6C39A"),
                areia = cor("#E8AC82"), tinta = cor("#4A2415"),
                suave = cor("#7C4A34"), verde = cor("#2A5F5B"),
                verdeProfundo = cor("#1E4A47"), coral = cor("#DE6B4A"),
                ambar = cor("#D98E32"), cartao = cor("#FFF3E2"),
                cartaoSuave = cor("#FBE3CC"), borda = cor("#D9A276"),
                luz = cor("#FF9E64"), escuro = false)
            else -> Mare(
                nome = "noite", frase = "água escura, areia morna",
                ceuTopo = cor("#1B3A3A"), ceuMeio = cor("#2A4A44"),
                areia = cor("#3A3B30"), tinta = cor("#FFF1DC"),
                suave = cor("#DEC7A8"), verde = cor("#8FD0C2"),
                verdeProfundo = cor("#35706A"), coral = cor("#F2A07E"),
                ambar = cor("#E9B44C"), cartao = cor("#22423E"),
                cartaoSuave = cor("#2B4F49"), borda = cor("#47776C"),
                luz = cor("#F7E7C3"), escuro = true)
        }
    }

    /** Registra uma pintura que se refaz quando a fase da maré muda. */
    private fun aoRecolorir(pintar: () -> Unit) {
        recolorir.add(pintar)
        pintar()
    }

    private fun aplicarMare() {
        mare = mareDoDia()
        for (selo in selosMare) {
            selo.text = "◐  maré da ${mare.nome} · ${mare.frase}"
        }
        for (pintar in recolorir) pintar()
        if (::fundoMare.isInitialized) fundoMare.invalidate()
        window.statusBarColor = mare.ceuTopo
        window.navigationBarColor = mare.areia
        window.setBackgroundDrawable(ColorDrawable(mare.areia))
    }

    private fun aplicarMareSeMudou() {
        if (mareDoDia().nome != mare.nome) aplicarMare()
    }

    /** Fundo vivo: céu em degradê, sol/lua com halo, seixos e três
     *  ondas translúcidas respirando devagar na base da tela. */
    private inner class FundoMareView(context: Context) : View(context) {
        private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
        private var fase = 0f
        private var animador: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animador == null) {
                animador = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 16000
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        fase = it.animatedValue as Float
                        invalidate()
                    }
                }
            }
            animador?.start()
        }

        override fun onDetachedFromWindow() {
            animador?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val m = mare

            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(m.ceuTopo, m.ceuMeio, m.areia),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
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
                // Crateras discretas da lua.
                pincel.color = comAlfa(m.ceuMeio, 70)
                canvas.drawCircle(cx - raio * 0.3f, cy - raio * 0.15f,
                    raio * 0.18f, pincel)
                canvas.drawCircle(cx + raio * 0.25f, cy + raio * 0.3f,
                    raio * 0.13f, pincel)
            }

            // Seixos espalhados (posições fixas, como na areia).
            val seixos = listOf(
                Triple(0.10f, 0.30f, m.coral),
                Triple(0.90f, 0.42f, m.verde),
                Triple(0.06f, 0.62f, m.ambar),
                Triple(0.94f, 0.70f, m.coral),
                Triple(0.16f, 0.82f, m.verde)
            )
            for ((i, seixo) in seixos.withIndex()) {
                val sx = w * seixo.first
                val sy = h * seixo.second
                val largura = dp(26 + i * 7).toFloat()
                val altura = largura * 0.55f
                pincel.color = comAlfa(seixo.third, if (m.escuro) 54 else 42)
                canvas.save()
                canvas.rotate(-18f + i * 11f, sx, sy)
                canvas.drawOval(RectF(sx - largura / 2, sy - altura / 2,
                    sx + largura / 2, sy + altura / 2), pincel)
                canvas.restore()
            }

            // Três ondas na base, deslizando bem devagar.
            val coresOnda = intArrayOf(m.verde, m.coral, m.ambar)
            val alfasOnda = intArrayOf(46, 36, 30)
            for (i in 0..2) {
                val baseY = h * (0.855f + i * 0.045f)
                val amplitude = dp(9 + i * 4).toFloat()
                val caminho = Path()
                caminho.moveTo(0f, h)
                caminho.lineTo(0f, baseY)
                val passos = 24
                for (p in 1..passos) {
                    val x = w * p / passos
                    val y = baseY + sin(
                        (p.toFloat() / passos) * 2f * PI.toFloat() * 1.5f +
                            fase * 2f * PI.toFloat() + i * 1.3f) * amplitude
                    caminho.lineTo(x, y)
                }
                caminho.lineTo(w, h)
                caminho.close()
                pincel.color = comAlfa(coresOnda[i], alfasOnda[i])
                canvas.drawPath(caminho, pincel)
            }
        }
    }

    // ---------- peças da composição ----------

    /** Cantos assimétricos de seixo: nenhum cartão é um retângulo igual. */
    private fun formaSeixo(raio: Int): GradientDrawable {
        val r = dp(raio).toFloat()
        val r2 = dp((raio * 0.45f).toInt().coerceAtLeast(6)).toFloat()
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(r, r, r2, r2, r, r, r2, r2)
        }
    }

    private fun pintarSeixo(
        v: View,
        preenchimento: (Mare) -> Int,
        borda: (Mare) -> Int = { it.borda },
        raio: Int = 26,
        espessuraBorda: Int = 1
    ) {
        aoRecolorir {
            v.background = formaSeixo(raio).apply {
                setColor(preenchimento(mare))
                setStroke(dp(espessuraBorda), borda(mare))
            }
        }
    }

    /** Microinteração de toque: afunda um fio e volta com respiro,
     *  com ondulação coral — sem roubar o clique de ninguém. */
    private fun toque(v: View) {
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

    private fun texto(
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

    /** Rótulo pequeno espaçado, como marca na areia. */
    private fun rotulo(rotuloTexto: String): TextView {
        return texto(11f, { it.verde }, negrito = true).apply {
            text = rotuloTexto
            letterSpacing = 0.18f
        }
    }

    private fun seloDaMare(): TextView {
        val selo = texto(11.5f, { it.verde }, negrito = true).apply {
            letterSpacing = 0.06f
            setPadding(dp(13), dp(7), dp(13), dp(7))
        }
        aoRecolorir {
            selo.background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(comAlfa(mare.cartaoSuave, 225))
                setStroke(dp(1), mare.borda)
            }
            selo.text = "◐  maré da ${mare.nome} · ${mare.frase}"
        }
        selosMare.add(selo)
        selo.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        return selo
    }

    /** Logo sobre placa de areia clara: lê bem de madrugada ao entardecer. */
    private fun placaLogo(larguraDp: Int): FrameLayout {
        val placa = FrameLayout(this)
        placa.background = formaSeixo(30).apply {
            setColor(cor("#FFF3DF"))
            setStroke(dp(1), cor("#E8C39A"))
        }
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

    private fun botao(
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
            minHeight = dp(if (estilo == "fantasma") 44 else 58)
            setPadding(dp(20), dp(13), dp(20), dp(13))
            aoRecolorir {
                val cores = when (estilo) {
                    "primario" -> intArrayOf(mare.verde, mare.verdeProfundo)
                    "coral" -> intArrayOf(mare.coral, mare.ambar)
                    "fantasma" -> intArrayOf(
                        comAlfa(mare.cartaoSuave, 0),
                        comAlfa(mare.cartaoSuave, 0))
                    else -> intArrayOf(mare.cartao, mare.cartaoSuave)
                }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, cores).apply {
                    val r = dp(24).toFloat()
                    val r2 = dp(11).toFloat()
                    cornerRadii = floatArrayOf(r, r, r2, r2, r, r, r2, r2)
                    if (estilo == "secundario") {
                        setStroke(dp(1), mare.borda)
                    }
                }
                setTextColor(when (estilo) {
                    "primario" -> cor("#FFF8EE")
                    "coral" -> cor("#3D1E10")
                    "fantasma" -> mare.verde
                    else -> mare.tinta
                })
            }
            toque(this)
            setOnClickListener { aoTocar() }
        }
    }

    private fun campo(
        dica: String,
        numerico: Boolean,
        codigoGrande: Boolean = false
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
            inputType = if (numerico)
                InputType.TYPE_CLASS_NUMBER
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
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
                setHintTextColor(comAlfa(mare.suave, 190))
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

    private fun margem(v: View, topo: Int) {
        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        p.topMargin = dp(topo)
        v.layoutParams = p
    }

    /** Coluna estreita e centrada no tablet; respiro generoso no celular. */
    private fun margemLateral(): Int {
        val larguraDp = resources.displayMetrics.widthPixels /
            resources.displayMetrics.density
        return maxOf(26, ((larguraDp - 560f) / 2f).toInt())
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
    private fun linhaDaMare(): View {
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

    // ---------- tela de conexão / busca de PCs ----------

    private fun montarTelaConexao(): ScrollView {
        val coluna = colunaBase()
        colunaConexao = coluna

        coluna.addView(seloDaMare())
        val placa = placaLogo(212)
        (placa.layoutParams as LinearLayout.LayoutParams).topMargin = dp(18)
        coluna.addView(placa)

        coluna.addView(rotulo("PAINEL DE ATALHOS · REDE LOCAL")
            .also { margem(it, 28) })
        coluna.addView(texto(37f, { it.tinta }, serifada = true,
            negrito = true).apply {
            text = "Seu PC,\nna palma da mão."
            setLineSpacing(0f, 1.04f)
        }.also { margem(it, 8) })
        coluna.addView(texto(15.5f, { it.suave }).apply {
            text = "Toque num computador encontrado e aprove o pedido " +
                "na tela dele. Sem digitar nada, sem sair do sofá."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 12) })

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
                val v = it.animatedValue as Float
                pontoStatus.alpha = v
                val escala = 0.8f + v * 0.35f
                pontoStatus.scaleX = escala
                pontoStatus.scaleY = escala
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

        coluna.addView(rotulo("COMPUTADORES NA REDE")
            .also { margem(it, 30) })
        listaPcs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        margem(listaPcs, 6)
        coluna.addView(listaPcs)

        val btnBuscar = botao("↻   Buscar de novo", "secundario") {
            buscarNaRede()
        }
        margem(btnBuscar, 16)
        coluna.addView(btnBuscar)

        val linha = linhaDaMare()
        (linha.layoutParams as LinearLayout.LayoutParams).topMargin = dp(34)
        coluna.addView(linha)

        // Outras formas: cartão que se abre como concha.
        secaoOutrasFormas = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val chevron = texto(22f, { it.coral }, negrito = true).apply {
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

        secaoOutrasFormas.addView(rotulo("PELA CÂMERA")
            .also { margem(it, 24) })
        val btnQr = botao("Escanear o QR code do PC", "coral") {
            escanearQr()
        }
        margem(btnQr, 10)
        secaoOutrasFormas.addView(btnQr)
        secaoOutrasFormas.addView(texto(13f, { it.suave }).apply {
            text = "Aponte para o QR que aparece na janela do Omn9 " +
                "no computador."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 10) })

        secaoOutrasFormas.addView(rotulo("PELO CÓDIGO")
            .also { margem(it, 26) })
        secaoOutrasFormas.addView(texto(13f, { it.suave }).apply {
            text = "O código aparece no PC, no botão Aparelhos do " +
                "painel ou em bandeja → Parear aparelho."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 8) })
        secaoOutrasFormas.addView(texto(12.5f, { it.suave },
            negrito = true).apply { text = "Endereço do PC" }
            .also { margem(it, 16) })
        campoEndereco = campo("ex.: 192.168.0.10:8199", false)
        margem(campoEndereco, 7)
        secaoOutrasFormas.addView(campoEndereco)
        secaoOutrasFormas.addView(texto(12.5f, { it.suave },
            negrito = true).apply { text = "Código de 6 dígitos" }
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
        margem(secaoOutrasFormas, 0)
        coluna.addView(secaoOutrasFormas)

        // Rodapé discreto: versão + atualizações.
        val rodape = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val versaoAtual = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) { "" }
        val textoVersao = texto(12.5f, { it.suave }).apply {
            text = "Omn9 $versaoAtual · maré baixa"
        }
        textoVersao.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        rodape.addView(textoVersao)
        val btnAtualizacoes = botao("Verificar atualizações", "fantasma") {
            verificarAtualizacao(manual = true)
        }
        btnAtualizacoes.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        rodape.addView(btnAtualizacoes)
        margem(rodape, 36)
        coluna.addView(rodape)

        return rolagem(coluna)
    }

    /** Cartão-seixo de um PC encontrado: inicial em círculo de água,
     *  nome em destaque, endereço em mono e seta coral. */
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
            inicial.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(mare.verde, mare.coral)).apply {
                shape = GradientDrawable.OVAL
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
        textos.addView(texto(12.5f, { it.coral }, negrito = true).apply {
            text = "Toque para pedir conexão"
        }.also { margem(it, 5) })
        val paramsTextos = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsTextos.leftMargin = dp(15)
        textos.layoutParams = paramsTextos
        cartao.addView(textos)

        val seta = texto(30f, { it.coral }, negrito = true).apply {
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
        pintarSeixo(v, { comAlfa(it.cartaoSuave, 170) }, raio = 28)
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

        coluna.addView(rotulo("PEDIDO ENVIADO PELA REDE")
            .also { margem(it, 30) })
        aguardandoTitulo = texto(30f, { it.tinta }, serifada = true,
            negrito = true).apply {
            setLineSpacing(0f, 1.12f)
        }
        margem(aguardandoTitulo, 10)
        coluna.addView(aguardandoTitulo)
        coluna.addView(texto(15f, { it.suave }).apply {
            text = "Confira se este código aparece no computador " +
                "e toque em Aprovar lá."
            setLineSpacing(0f, 1.3f)
        }.also { margem(it, 12) })

        // O código de conferência mora num seixo de borda coral.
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

        // Passo a passo curto, sem parede de texto.
        val passos = listOf(
            "Confira se o código é igual nos dois lados",
            "Aprove o pedido na janela do computador",
            "O painel abre sozinho — e fica guardado para a próxima"
        )
        for ((i, passo) in passos.withIndex()) {
            val fileira = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val numero = texto(14f, { cor("#FFF8EE") }, serifada = true,
                negrito = true).apply {
                text = "${i + 1}"
                gravity = Gravity.CENTER
            }
            aoRecolorir {
                numero.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(mare.verdeProfundo)
                }
            }
            numero.layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            fileira.addView(numero)
            val textoPasso = texto(14.5f, { it.tinta }).apply {
                text = passo
                setLineSpacing(0f, 1.25f)
            }
            val paramsPasso = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            paramsPasso.leftMargin = dp(13)
            textoPasso.layoutParams = paramsPasso
            fileira.addView(textoPasso)
            margem(fileira, if (i == 0) 28 else 16)
            coluna.addView(fileira)
        }

        val btnCancelar = botao("Cancelar pedido", "secundario") {
            cancelarSolicitacao()
        }
        margem(btnCancelar, 34)
        coluna.addView(btnCancelar)
        coluna.addView(texto(12.5f, { it.suave }).apply {
            text = "Se não foi você que pediu, cancele aqui e recuse " +
                "no computador."
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }.also { margem(it, 16) })

        return rolagem(coluna)
    }

    private fun mostrarConexao(mensagem: String?) {
        mostrandoPainel = false
        fundoMare.visibility = View.VISIBLE
        telaConexao.visibility = View.VISIBLE
        telaAguardando.visibility = View.GONE
        web.visibility = View.GONE
        btnTrocarPc.visibility = View.GONE
        if (mensagem != null) status.text = mensagem
        animarEntrada(colunaConexao)
    }

    private fun mostrarAguardando() {
        telaConexao.visibility = View.GONE
        telaAguardando.visibility = View.VISIBLE
        animarEntrada(colunaAguardando)
    }

    private fun abrirPainel(endereco: String) {
        mostrandoPainel = true
        prefs.edit().putString("endereco", endereco).apply()
        telaConexao.visibility = View.GONE
        telaAguardando.visibility = View.GONE
        fundoMare.visibility = View.GONE
        web.visibility = View.VISIBLE
        btnTrocarPc.visibility = View.VISIBLE
        btnTrocarPc.alpha = 0f
        btnTrocarPc.translationY = dp(14).toFloat()
        btnTrocarPc.animate().alpha(1f).translationY(0f)
            .setStartDelay(250).setDuration(420)
            .setInterpolator(DecelerateInterpolator()).start()
        web.loadUrl(endereco)
    }

    /** Diálogo na mesma identidade: seixo de cartão, título serifado
     *  e botões da maré — a lógica de cada botão não muda. */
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
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(24), dp(26), dp(6))
        }
        val placa = placaLogo(124)
        coluna.addView(placa)
        coluna.addView(rotulo(rotuloDialogo).also { margem(it, 20) })
        coluna.addView(texto(24f, { it.tinta }, serifada = true,
            negrito = true).apply {
            text = titulo
            setLineSpacing(0f, 1.12f)
        }.also { margem(it, 8) })
        coluna.addView(texto(14.5f, { it.suave }).apply {
            text = mensagem
            setLineSpacing(0f, 1.35f)
        }.also { margem(it, 10) })

        val dialogo = AlertDialog.Builder(this)
            .setView(coluna)
            .setPositiveButton(positivo) { _, _ -> aoPositivo() }
            .setNegativeButton(negativo) { _, _ -> aoNegativo?.invoke() }
            .create()
        dialogo.setOnShowListener {
            dialogo.window?.setBackgroundDrawable(
                formaSeixo(30).apply {
                    setColor(mare.cartao)
                    setStroke(dp(1), mare.borda)
                })
            dialogo.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                setTextColor(mare.verde)
                typeface = Typeface.create("sans-serif-medium",
                    Typeface.BOLD)
                isAllCaps = false
            }
            dialogo.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
                setTextColor(mare.suave)
                isAllCaps = false
            }
        }
        dialogo.show()
    }

    // ---------- atualizacao automatica (por cima, preservando tudo) ----------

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

    /** Consulta as Releases do GitHub; sem internet, falha em silencio. */
    private fun verificarAtualizacao(manual: Boolean) {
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
                val atual = try {
                    packageManager.getPackageInfo(packageName, 0).versionName
                        ?: "0"
                } catch (e: Exception) { "0" }
                handler.post {
                    when {
                        versao.isEmpty() || urlApk.isNullOrEmpty() -> {
                            if (manual) Toast.makeText(this,
                                "Não consegui verificar agora.",
                                Toast.LENGTH_SHORT).show()
                        }
                        versaoMaisNova(versao, atual) -> {
                            if (manual || prefs.getString(
                                    "versaoSilenciada", null) != versao) {
                                mostrarDialogoAtualizacao(versao, urlApk)
                            }
                        }
                        manual -> Toast.makeText(this,
                            "Você já está na versão mais recente ($atual).",
                            Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) handler.post {
                    Toast.makeText(this,
                        "Não consegui verificar. Confira a internet.",
                        Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun mostrarDialogoAtualizacao(versao: String, urlApk: String) {
        dialogoMare(
            rotuloDialogo = "ATUALIZAÇÃO POR CIMA",
            titulo = "Nova versão do Omn9",
            mensagem = "A versão $versao está disponível. Ela instala " +
                "por cima da atual, preservando seu PC pareado e tudo " +
                "que já está configurado.",
            positivo = "Atualizar agora",
            negativo = "Depois",
            aoPositivo = { baixarEInstalarAtualizacao(urlApk) },
            aoNegativo = {
                prefs.edit().putString("versaoSilenciada", versao).apply()
            })
    }

    /** Baixa o APK e abre o instalador do sistema (ele confirma). */
    private fun baixarEInstalarAtualizacao(urlApk: String) {
        Toast.makeText(this, "Baixando atualização…",
            Toast.LENGTH_SHORT).show()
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
                handler.post { abrirInstalador(arquivo) }
            } catch (e: Exception) {
                handler.post {
                    Toast.makeText(this,
                        "Não consegui baixar a atualização. " +
                            "Tente de novo com internet estável.",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun abrirInstalador(arquivo: File) {
        // Android 8+: o usuario precisa permitir "instalar apps
        // desconhecidos" para o Omn9; sem isso, orienta e abre a tela.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            dialogoMare(
                rotuloDialogo = "PERMISSÃO DO ANDROID",
                titulo = "Permitir a instalação",
                mensagem = "Para atualizar por cima, o Android pede " +
                    "uma permissão: permita ao Omn9 instalar " +
                    "atualizações e toque em Verificar atualizações " +
                    "de novo.",
                positivo = "Abrir permissão",
                negativo = "Agora não",
                aoPositivo = {
                    try {
                        startActivity(Intent(
                            android.provider.Settings
                                .ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")))
                    } catch (e: Exception) {
                        Toast.makeText(this,
                            "Abra Configurações → Apps → Omn9 → " +
                                "Instalar apps desconhecidos.",
                            Toast.LENGTH_LONG).show()
                    }
                })
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                this, "br.omn9.app.fileprovider", arquivo)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri,
                    "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this,
                "Não consegui abrir o instalador. Baixe pelo site " +
                    "do Omn9 e instale por cima.",
                Toast.LENGTH_LONG).show()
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
        if (codigo.isNullOrBlank()) {
            // QR sem codigo: so o endereco; abre e o painel pede pareamento.
            campoEndereco.setText("$host:$porta")
            abrirPainel(endereco)
        } else {
            parear(endereco, codigo)
        }
    }

    // ---------- caminho 2: buscar na rede ----------

    private data class PcAchado(val nome: String, val endereco: String)

    private fun buscarNaRede(reconectar: Boolean = false) {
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
            val achados = linkedMapOf<String, PcAchado>()
            val wifi = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("omn9-descoberta")
            try {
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
                    // Coleta todas as respostas por ate 3s (pode haver
                    // mais de um PC com Omn9 na rede).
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
            } catch (e: Exception) {
                // Sem resposta: mensagem abaixo.
            } finally {
                runCatching { if (lock.isHeld) lock.release() }
                buscando = false
            }
            val lista = achados.values.toList()
            if (reconectar && lista.isNotEmpty()) {
                val nomeSalvo = prefs.getString("nomePc", null)
                val candidatos = lista.sortedByDescending {
                    it.nome == nomeSalvo
                }
                for (pc in candidatos) {
                    if (credencialVale(pc.endereco)) {
                        runOnUiThread {
                            prefs.edit().putString("nomePc", pc.nome)
                                .apply()
                            abrirPainel(pc.endereco)
                        }
                        return@thread
                    }
                }
            }
            runOnUiThread {
                listaPcs.removeAllViews()
                if (lista.isEmpty()) {
                    status.text = if (reconectar)
                        "Não achei seu PC ainda. Seu pareamento está " +
                            "guardado: confira se o Omn9 está aberto " +
                            "nele e no mesmo Wi-Fi, depois toque em " +
                            "Buscar de novo."
                    else "Nenhum PC encontrado. Confira se o " +
                        "Omn9 está aberto no computador e no mesmo " +
                        "Wi-Fi, depois toque em Buscar de novo."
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
            }
        }
    }

    /** A credencial guardada ainda vale neste PC? (IP pode ter mudado) */
    private fun credencialVale(endereco: String): Boolean {
        val credencial = prefs.getString("credencial", "") ?: ""
        if (credencial.isEmpty()) return false
        return try {
            val conexao = URL("$endereco/api/estado")
                .openConnection() as HttpURLConnection
            conexao.connectTimeout = 4000
            conexao.readTimeout = 4000
            conexao.setRequestProperty("X-Omn9-Aparelho", credencial)
            if (conexao.responseCode !in 200..299) false
            else JSONObject(
                conexao.inputStream.bufferedReader().readText())
                .optBoolean("pareado", false)
        } catch (e: Exception) {
            false
        }
    }

    private fun tocarPc(pc: PcAchado) {
        val credencial = prefs.getString("credencial", "") ?: ""
        if (credencial.isEmpty()) {
            prefs.edit().putString("nomePc", pc.nome).apply()
            solicitarConexao(pc)
            return
        }
        // Ja pareado: reaproveita a credencial mesmo se o endereco
        // mudou. So pede aprovacao de novo se ela nao valer mais
        // (ex.: aparelho revogado no PC) -- nunca por falha de rede
        // nem por atualizacao do aplicativo.
        status.text = "Reconectando a ${pc.nome}…"
        thread {
            val vale = credencialVale(pc.endereco)
            runOnUiThread {
                prefs.edit().putString("nomePc", pc.nome).apply()
                if (vale) abrirPainel(pc.endereco)
                else solicitarConexao(pc)
            }
        }
    }

    // ---------- caminho principal: pedir e aprovar no PC ----------

    private fun postJson(endereco: String, rota: String,
                         corpo: JSONObject): Pair<Int, JSONObject?> {
        val conexao = URL("$endereco$rota")
            .openConnection() as HttpURLConnection
        conexao.requestMethod = "POST"
        conexao.connectTimeout = 5000
        conexao.readTimeout = 5000
        conexao.doOutput = true
        conexao.setRequestProperty("Content-Type", "application/json")
        conexao.outputStream.use { it.write(corpo.toString().toByteArray()) }
        val texto = (if (conexao.responseCode in 200..299)
            conexao.inputStream else conexao.errorStream)
            ?.bufferedReader()?.readText() ?: ""
        return conexao.responseCode to
            runCatching { JSONObject(texto) }.getOrNull()
    }

    private fun solicitarConexao(pc: PcAchado) {
        val geracao = ++solicitacaoGeracao
        val nonce = UUID.randomUUID().toString() + "-omn9"
        status.text = "Pedindo conexão para ${pc.nome}…"
        thread {
            var id: String? = null
            var conferencia = ""
            var erro: String? = null
            try {
                val (codigoHttp, json) = postJson(
                    pc.endereco, "/api/pareamento/solicitar",
                    JSONObject().put("nome", nomeAparelho())
                        .put("nonce", nonce))
                if (codigoHttp in 200..299) {
                    id = json?.optString("id")?.takeIf { it.isNotBlank() }
                    conferencia = json?.optString("conferencia") ?: ""
                    if (id == null) erro = "Resposta inesperada do PC."
                } else {
                    erro = json?.optString("erro")?.takeIf { it.isNotBlank() }
                        ?: "Não deu para pedir conexão."
                }
            } catch (e: Exception) {
                erro = "Sem resposta do PC. Confira o Wi-Fi e se o " +
                    "Omn9 está aberto nele."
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
                aguardandoTitulo.text = "Aguardando aprovação em ${pc.nome}"
                aguardandoCodigo.text = conferencia
                mostrarAguardando()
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
            var credencial: String? = null
            try {
                val (_, json) = postJson(
                    pc.endereco, "/api/pareamento/status",
                    JSONObject().put("id", id).put("nonce", nonce))
                estado = json?.optString("estado") ?: "pendente"
                credencial = json?.optString("credencial")
                    ?.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                // Falha passageira de rede: continua tentando.
            }
            val estadoFinal = estado
            val credencialFinal = credencial
            runOnUiThread {
                if (geracao != solicitacaoGeracao) return@runOnUiThread
                when {
                    estadoFinal == "aprovado" && credencialFinal != null -> {
                        prefs.edit()
                            .putString("credencial", credencialFinal)
                            .putString("endereco", pc.endereco)
                            .putString("nomePc", pc.nome)
                            .apply()
                        Toast.makeText(this, "Aparelho conectado ✓",
                            Toast.LENGTH_SHORT).show()
                        abrirPainel(pc.endereco)
                    }
                    estadoFinal == "recusado" -> {
                        mostrarConexao("Conexão recusada no PC. " +
                            "Toque no computador para tentar de novo.")
                    }
                    estadoFinal == "expirado" ||
                        System.currentTimeMillis() > limite -> {
                        mostrarConexao("O pedido expirou. Toque no " +
                            "computador para tentar de novo.")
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

    // ---------- caminho 3: codigo digitado ----------

    private fun conectarComCodigo() {
        var endereco = campoEndereco.text.toString().trim()
            .removePrefix("http://").removePrefix("https://")
            .trimEnd('/')
        val codigo = campoCodigo.text.toString().trim()
        if (endereco.isBlank()) {
            status.text = "Digite o endereço do PC (aparece no botão " +
                "Aparelhos do painel) ou busque na rede."
            return
        }
        if (!endereco.contains(":")) endereco += ":8199"
        if (codigo.length != 6 || !codigo.all { it.isDigit() }) {
            status.text = "O código tem 6 dígitos, só números."
            return
        }
        parear("http://$endereco", codigo)
    }

    /** Pareia pelo app e guarda a credencial; depois abre o painel. */
    private fun parear(endereco: String, codigo: String) {
        status.text = "Pareando com o PC…"
        thread {
            var credencial: String? = null
            var erro: String? = null
            try {
                val conexao = URL("$endereco/api/pareamento/confirmar")
                    .openConnection() as HttpURLConnection
                conexao.requestMethod = "POST"
                conexao.connectTimeout = 5000
                conexao.readTimeout = 5000
                conexao.doOutput = true
                conexao.setRequestProperty("Content-Type", "application/json")
                val corpo = JSONObject()
                    .put("codigo", codigo)
                    .put("nome", nomeAparelho())
                    .toString()
                conexao.outputStream.use { it.write(corpo.toByteArray()) }
                val texto = (if (conexao.responseCode in 200..299)
                    conexao.inputStream else conexao.errorStream)
                    ?.bufferedReader()?.readText() ?: ""
                val json = runCatching { JSONObject(texto) }.getOrNull()
                if (conexao.responseCode in 200..299) {
                    credencial = json?.optString("credencial")
                        ?.takeIf { it.isNotBlank() }
                    if (credencial == null) erro = "Resposta inesperada do PC."
                } else {
                    erro = json?.optString("erro")?.takeIf { it.isNotBlank() }
                        ?: "Não deu para parear (código ${conexao.responseCode})."
                }
            } catch (e: Exception) {
                erro = "Sem resposta do PC nesse endereço. Confira o " +
                    "endereço, o Wi-Fi e se o Omn9 está aberto."
            }
            val credencialFinal = credencial
            val erroFinal = erro
            runOnUiThread {
                if (credencialFinal != null) {
                    prefs.edit()
                        .putString("credencial", credencialFinal)
                        .putString("endereco", endereco)
                        .apply()
                    Toast.makeText(this, "Aparelho pareado ✓",
                        Toast.LENGTH_SHORT).show()
                    abrirPainel(endereco)
                } else {
                    status.text = erroFinal ?: "Não deu para parear."
                }
            }
        }
    }

    private fun nomeAparelho(): String {
        val modelo = Build.MODEL?.trim().orEmpty()
        return if (modelo.isBlank()) "Aparelho Android" else modelo
    }

    // ---------- painel / sistema ----------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            telaAguardando.visibility == View.VISIBLE ->
                cancelarSolicitacao()
            mostrandoPainel && web.canGoBack() -> web.goBack()
            !mostrandoPainel &&
                !prefs.getString("endereco", null).isNullOrBlank() &&
                !(prefs.getString("credencial", "") ?: "").isBlank() ->
                abrirPainel(prefs.getString("endereco", "") ?: "")
            else -> super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        aplicarMareSeMudou()
        val ultima = prefs.getLong("ultimaVerificacaoAtualizacao", 0)
        if (System.currentTimeMillis() - ultima > 6 * 60 * 60 * 1000L) {
            verificarAtualizacao(manual = false)
        }
    }

    override fun onDestroy() {
        pulsoStatus?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) telaCheia()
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

    /** Ponte para a pagina: vibracao e credencial guardada no app. */
    class Ponte(private val activity: MainActivity) {
        @JavascriptInterface
        fun vibrar(ms: Int) {
            val vibrator = activity
                .getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator.vibrate(VibrationEffect.createOneShot(
                ms.toLong().coerceIn(1, 200),
                VibrationEffect.DEFAULT_AMPLITUDE))
        }

        @JavascriptInterface
        fun redescobrir() {
            activity.runOnUiThread {
                activity.mostrarConexao(null)
                activity.buscarNaRede()
            }
        }

        @JavascriptInterface
        fun guardarCredencial(credencial: String) {
            activity.prefs.edit().putString("credencial", credencial).apply()
        }

        @JavascriptInterface
        fun lerCredencial(): String =
            activity.prefs.getString("credencial", "") ?: ""
    }
}
