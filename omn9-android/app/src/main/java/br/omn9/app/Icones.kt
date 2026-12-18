package br.omn9.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Ícones do Omn9 desenhados nativamente (Canvas), nos mesmos nomes
 * de ICONES do painel do PC: o atalho guarda só o nome ("volup",
 * "folder"…) e cada plataforma desenha o símbolo na sua língua —
 * aqui, traço de Canvas no espaço 24x24 dos SVGs originais. Ícone
 * de imagem ("img:…", programa real ou imagem enviada) vem do
 * servidor e fica em cache de memória + disco (CacheIcones).
 * Nunca emoji: símbolo desenhado ou a inicial do nome na pedra.
 */
internal object DesenhoIcone {

    /** Desenha o símbolo [nome] centrado em (cx, cy), com lado
     *  [tamanho] px, na cor dada. Nome desconhecido vira a grade. */
    fun desenhar(
        canvas: Canvas, nome: String,
        cx: Float, cy: Float, tamanho: Float, cor: Int
    ) {
        val p = Pintor(canvas, cx - tamanho / 2f, cy - tamanho / 2f,
            tamanho / 24f, cor)
        when (nome) {
            "routes" -> {
                p.circulo(6f, 19f, 3f); p.circulo(18f, 5f, 3f)
                p.caminho(listOf(9f to 19f, 15f to 19f))
                p.arco(12f, 13f, 3f, 0f, 180f)
                p.arco(12f, 11f, 3f, 180f, 180f)
                p.linha(15f, 8f, 15f, 5f)
            }
            "volup" -> { p.altoFalante(); p.arco(15.5f, 12f, 4.6f, -50f, 100f)
                p.arco(15.5f, 12f, 8f, -50f, 100f) }
            "voldown" -> { p.altoFalante(); p.arco(15.5f, 12f, 4.6f, -50f, 100f) }
            "mute" -> { p.altoFalante(); p.linha(16f, 9f, 22f, 15f)
                p.linha(22f, 9f, 16f, 15f) }
            "camera" -> {
                p.ret(2f, 7f, 20f, 14f, 2f)
                p.caminho(listOf(7f to 7f, 9f to 4f, 15f to 4f, 17f to 7f))
                p.circulo(12f, 14f, 3.6f)
            }
            "gauge" -> {
                p.arco(12f, 13f, 8f, 140f, 260f)
                p.linha(12f, 13f, 16f, 9f); p.ponto(12f, 13f, 1.6f)
            }
            "terminal" -> {
                p.caminho(listOf(4f to 17f, 10f to 11f, 4f to 5f))
                p.linha(12f, 19f, 20f, 19f)
            }
            "folder" -> {
                val caminho = Path().apply {
                    moveTo(2f, 20f); lineTo(2f, 5f); quadTo(2f, 3f, 4f, 3f)
                    lineTo(9f, 3f); lineTo(11f, 6f); lineTo(20f, 6f)
                    quadTo(22f, 6f, 22f, 8f); lineTo(22f, 19f)
                    quadTo(22f, 21f, 20f, 21f); lineTo(4f, 21f)
                    quadTo(2f, 21f, 2f, 20f); close()
                }
                p.caminhoLivre(caminho, preencher = true)
            }
            "lock" -> {
                p.ret(4f, 11f, 16f, 10f, 2f)
                p.arco(12f, 11f, 4.5f, 180f, 180f)
                p.ponto(12f, 16f, 1.6f)
            }
            "globe" -> {
                p.circulo(12f, 12f, 9.5f); p.linha(2.5f, 12f, 21.5f, 12f)
                p.elipse(12f, 12f, 4.2f, 9.5f)
            }
            "play" -> p.poligono(listOf(7f to 4f, 20f to 12f, 7f to 20f))
            "pause" -> { p.retCheio(5.5f, 4f, 4.5f, 16f, 1f)
                p.retCheio(14f, 4f, 4.5f, 16f, 1f) }
            "next" -> { p.poligono(listOf(5f to 4f, 15f to 12f, 5f to 20f))
                p.retCheio(16.5f, 4f, 3.5f, 16f, 1f) }
            "prev" -> { p.poligono(listOf(19f to 4f, 9f to 12f, 19f to 20f))
                p.retCheio(4f, 4f, 3.5f, 16f, 1f) }
            "stop" -> p.retCheio(5f, 5f, 14f, 14f, 2f)
            "music" -> {
                p.caminho(listOf(9f to 18f, 9f to 5f, 21f to 3f, 21f to 16f))
                p.circulo(6.5f, 18f, 2.8f); p.circulo(18.5f, 16f, 2.8f)
            }
            "game" -> {
                p.ret(2f, 7f, 20f, 11f, 5.5f)
                p.linha(7f, 10.5f, 7f, 14.5f); p.linha(5f, 12.5f, 9f, 12.5f)
                p.ponto(16f, 11f, 1.1f); p.ponto(18.5f, 14f, 1.1f)
            }
            "code" -> {
                p.caminho(listOf(16f to 18f, 22f to 12f, 16f to 6f))
                p.caminho(listOf(8f to 18f, 2f to 12f, 8f to 6f))
            }
            "grid" -> {
                p.retCheio(3f, 3f, 7.5f, 7.5f, 2f)
                p.retCheio(13.5f, 3f, 7.5f, 7.5f, 2f)
                p.retCheio(3f, 13.5f, 7.5f, 7.5f, 2f)
                p.retCheio(13.5f, 13.5f, 7.5f, 7.5f, 2f)
            }
            "star" -> p.poligono(listOf(
                12f to 2.5f, 14.8f to 9f, 21.5f to 9.5f, 16.5f to 14f,
                18.2f to 21f, 12f to 17.2f, 5.8f to 21f, 7.5f to 14f,
                2.5f to 9.5f, 9.2f to 9f))
            "power" -> {
                p.linha(12f, 2.5f, 12f, 11f)
                p.arco(12f, 13f, 8f, -55f, 290f)
            }
            "key" -> {
                p.ret(2f, 6f, 20f, 12f, 2f)
                for (x in listOf(6f, 10f, 14f, 18f)) p.ponto(x, 10f, 1.1f)
                p.linha(7f, 14.5f, 17f, 14.5f)
            }
            "sun" -> {
                p.circulo(12f, 12f, 4f, preencher = true)
                for (i in 0 until 8) {
                    val ang = Math.toRadians(i * 45.0)
                    val c = kotlin.math.cos(ang).toFloat()
                    val s = kotlin.math.sin(ang).toFloat()
                    p.linha(12f + c * 6.5f, 12f + s * 6.5f,
                        12f + c * 9.5f, 12f + s * 9.5f)
                }
            }
            "moon" -> {
                val caminho = Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    // Crescente: arco externo e arco interno recortado
                    // pela regra even-odd do preenchimento.
                    addArc(RectF(3f, 3f, 21f, 21f), 55f, 250f)
                    addArc(RectF(7.5f, 2f, 23f, 17.5f), 250f, -250f)
                    close()
                }
                p.caminhoLivre(caminho, preencher = true)
            }
            "monitor" -> {
                p.ret(2f, 3.5f, 20f, 13.5f, 2f)
                p.linha(8f, 21f, 16f, 21f); p.linha(12f, 17f, 12f, 21f)
            }
            "desktop" -> {
                p.ret(3f, 4f, 18f, 13f, 2f)
                p.caminho(listOf(3f to 14f, 8f to 10f, 12f to 13f,
                    15f to 11f, 21f to 15f))
                p.linha(9f, 21f, 15f, 21f); p.linha(12f, 17f, 12f, 21f)
            }
            "wifi" -> {
                p.arco(12f, 15f, 10f, 215f, 110f)
                p.arco(12f, 15.5f, 6f, 215f, 110f)
                p.ponto(12f, 19.5f, 1.5f)
            }
            "bluetooth" -> p.caminho(listOf(
                6.5f to 6.5f, 17.5f to 17.5f, 12f to 23f, 12f to 1f,
                17.5f to 6.5f, 6.5f to 17.5f))
            "gear" -> {
                p.circulo(12f, 12f, 3.2f)
                for (i in 0 until 8) {
                    val ang = Math.toRadians(i * 45.0)
                    val c = kotlin.math.cos(ang).toFloat()
                    val s = kotlin.math.sin(ang).toFloat()
                    p.linha(12f + c * 5.5f, 12f + s * 5.5f,
                        12f + c * 9.5f, 12f + s * 9.5f)
                }
            }
            "trash" -> {
                p.linha(3f, 6f, 21f, 6f)
                p.caminho(listOf(8f to 6f, 8f to 4f, 16f to 4f, 16f to 6f))
                p.caminho(listOf(5f to 6f, 6f to 20f, 18f to 20f, 19f to 6f))
                p.linha(10f, 11f, 10f, 16f); p.linha(14f, 11f, 14f, 16f)
            }
            "download" -> {
                p.linha(12f, 3f, 12f, 15f)
                p.caminho(listOf(6f to 10f, 12f to 16f, 18f to 10f))
                p.linha(4f, 21f, 20f, 21f)
            }
            "update" -> {
                p.linha(12f, 13f, 12f, 3f)
                p.caminho(listOf(7f to 8f, 12f to 3f, 17f to 8f))
                p.caminho(listOf(4f to 16f, 4f to 19f, 20f to 19f, 20f to 16f))
            }
            "image" -> {
                p.ret(3f, 3f, 18f, 18f, 2f)
                p.ponto(8.5f, 8.5f, 1.6f)
                p.caminho(listOf(21f to 15f, 16f to 10f, 5f to 21f))
            }
            "video" -> {
                p.ret(2f, 5f, 14f, 14f, 2f)
                p.poligono(listOf(16f to 10.5f, 22f to 7f, 22f to 17f,
                    16f to 13.5f))
            }
            "calc" -> {
                p.ret(5f, 2f, 14f, 20f, 2f); p.linha(8f, 6f, 16f, 6f)
                for (y in listOf(11f, 15f)) for (x in listOf(8.5f, 12f, 15.5f))
                    p.ponto(x, y, 1.1f)
            }
            "note" -> {
                p.caminho(listOf(14f to 2.5f, 6f to 2.5f, 4f to 4.5f,
                    4f to 19.5f, 6f to 21.5f, 18f to 21.5f, 20f to 19.5f,
                    20f to 8f, 14f to 2.5f))
                p.caminho(listOf(14f to 2.5f, 14f to 8f, 20f to 8f))
                p.linha(9f, 13f, 15f, 13f); p.linha(9f, 17f, 15f, 17f)
            }
            "brush" -> {
                p.caminho(listOf(18.5f to 2.5f, 21.5f to 5.5f, 12f to 15f,
                    8f to 16f, 9f to 12f, 18.5f to 2.5f))
                p.caminho(listOf(5f to 19f, 3.5f to 21.5f, 6.5f to 18.5f))
            }
            "clock" -> {
                p.circulo(12f, 12f, 9f)
                p.caminho(listOf(12f to 7f, 12f to 12f, 15f to 14f))
            }
            "clipboard" -> {
                p.ret(6f, 4f, 12f, 17f, 2f)
                p.arco(12f, 4f, 3f, 180f, 180f)
                p.linha(9f, 11f, 15f, 11f); p.linha(9f, 15f, 13f, 15f)
            }
            "smile" -> {
                p.circulo(12f, 12f, 9f)
                p.arco(12f, 13f, 4f, 20f, 140f)
                p.ponto(9f, 9.5f, 1.1f); p.ponto(15f, 9.5f, 1.1f)
            }
            "refresh" -> {
                p.arco(12f, 12f, 8.5f, -30f, 300f)
                p.caminho(listOf(21f to 3f, 21f to 9f, 15f to 9f))
            }
            "logout" -> {
                p.caminho(listOf(9f to 21f, 5f to 21f, 3f to 19f, 3f to 5f,
                    5f to 3f, 9f to 3f))
                p.caminho(listOf(16f to 17f, 21f to 12f, 16f to 7f))
                p.linha(21f, 12f, 9f, 12f)
            }
            "layers" -> {
                p.poligonoContorno(listOf(12f to 2.5f, 2f to 8f,
                    12f to 13.5f, 22f to 8f))
                p.caminho(listOf(2f to 14f, 12f to 19.5f, 22f to 14f))
            }
            "x" -> { p.linha(5f, 5f, 19f, 19f); p.linha(19f, 5f, 5f, 19f) }
            "swap" -> {
                p.caminho(listOf(7f to 4f, 3f to 8f, 7f to 12f))
                p.linha(3f, 8f, 17f, 8f)
                p.caminho(listOf(17f to 12f, 21f to 16f, 17f to 20f))
                p.linha(21f, 16f, 7f, 16f)
            }
            "search" -> {
                p.circulo(11f, 11f, 7f); p.linha(16.5f, 16.5f, 21f, 21f)
            }
            "onda" -> {
                val caminho = Path().apply {
                    moveTo(2f, 16f)
                    cubicTo(5f, 11f, 9f, 8f, 13f, 8f)
                    arcTo(RectF(8f, 8f, 18f, 18f), -90f, 270f, false)
                }
                p.caminhoLivre(caminho, preencher = false)
                val base = Path().apply {
                    moveTo(2f, 20.5f)
                    quadTo(6.5f, 18f, 11f, 20.5f)
                    quadTo(15.5f, 23f, 20f, 20.5f)
                }
                p.caminhoLivre(base, preencher = false)
            }
            "concha" -> {
                p.caminho(listOf(12f to 21f, 4f to 13f))
                p.arco(12f, 13f, 8.5f, 180f, 180f)
                p.linha(20f, 13f, 12f, 21f)
                p.linha(12f, 21f, 12f, 5.5f)
                p.linha(12f, 21f, 7f, 7.5f); p.linha(12f, 21f, 17f, 7.5f)
            }
            "pedra" -> {
                val caminho = Path().apply {
                    moveTo(3f, 15f)
                    cubicTo(4f, 10.5f, 8f, 8f, 12.5f, 8f)
                    cubicTo(17f, 8f, 20f, 11f, 21f, 14f)
                    cubicTo(21.6f, 16f, 19.5f, 18f, 16f, 18.6f)
                    cubicTo(11.4f, 19.4f, 6.6f, 18.8f, 4.6f, 17.6f)
                    cubicTo(3.2f, 16.7f, 2.7f, 16f, 3f, 15f)
                    close()
                }
                p.caminhoLivre(caminho, preencher = false)
                val brilho = Path().apply {
                    moveTo(7f, 12.5f)
                    quadTo(9.5f, 10.5f, 13.5f, 10.3f)
                }
                p.caminhoLivre(brilho, preencher = false)
            }
            "farol" -> {
                p.caminho(listOf(10f to 21f, 11f to 12f, 13f to 12f, 14f to 21f))
                p.linha(9.5f, 12f, 14.5f, 12f)
                p.caminho(listOf(10.5f to 8f, 13.5f to 8f, 14f to 12f, 10f to 12f))
                p.ponto(12f, 5.5f, 1.7f)
                p.linha(5f, 4f, 2.5f, 2.5f); p.linha(19f, 4f, 21.5f, 2.5f)
                p.linha(4f, 8f, 1.5f, 8f); p.linha(22.5f, 8f, 20f, 8f)
            }
            "gota" -> {
                val caminho = Path().apply {
                    moveTo(12f, 3f)
                    cubicTo(15f, 6.5f, 18f, 10f, 18f, 14f)
                    arcTo(RectF(6f, 8f, 18f, 20f), 0f, 180f, false)
                    cubicTo(6f, 10f, 9f, 6.5f, 12f, 3f)
                    close()
                }
                p.caminhoLivre(caminho, preencher = false)
                p.arco(12f, 14.5f, 2.8f, 90f, 110f)
            }
            "bussola" -> {
                p.circulo(12f, 12f, 9f)
                p.poligono(listOf(15.5f to 8.5f, 13f to 13f, 8.5f to 15.5f,
                    11f to 11f))
            }
            "tesoura" -> {
                p.circulo(6f, 6f, 3f); p.circulo(6f, 18f, 3f)
                p.linha(8.5f, 8f, 20f, 19f); p.linha(8.5f, 16f, 20f, 5f)
            }
            "recorte" -> {
                p.caminho(listOf(6f to 2f, 6f to 16f, 8f to 18f, 22f to 18f))
                p.caminho(listOf(2f to 6f, 16f to 6f, 18f to 8f, 18f to 22f))
            }
            "cast" -> {
                p.ret(2f, 4f, 20f, 14f, 2f)
                p.arco(5f, 19f, 4f, 270f, 90f)
                p.arco(5f, 19f, 7.5f, 270f, 90f)
                p.ponto(5.5f, 18.5f, 1.3f)
            }
            "calendario" -> {
                p.ret(3f, 5f, 18f, 16f, 2f); p.linha(3f, 10f, 21f, 10f)
                p.linha(8f, 3f, 8f, 7f); p.linha(16f, 3f, 16f, 7f)
            }
            "email" -> {
                p.ret(2f, 5f, 20f, 14f, 2f)
                p.caminho(listOf(3f to 7f, 12f to 13f, 21f to 7f))
            }
            "chat" -> {
                val caminho = Path().apply {
                    moveTo(21f, 12f)
                    arcTo(RectF(3f, 4f, 21f, 20f), 0f, 300f, false)
                    lineTo(4f, 20f); lineTo(6f, 17f)
                    arcTo(RectF(3f, 4f, 21f, 20f), 140f, 220f, false)
                    close()
                }
                p.caminhoLivre(caminho, preencher = false)
                for (x in listOf(8.5f, 12f, 15.5f)) p.ponto(x, 12f, 1.2f)
            }
            "livro" -> {
                p.caminho(listOf(12f to 6f, 8f to 4.2f, 4f to 4f, 4f to 18f,
                    8f to 18.2f, 12f to 20f, 16f to 18.2f, 20f to 18f,
                    20f to 4f, 16f to 4.2f, 12f to 6f))
                p.linha(12f, 6f, 12f, 20f)
            }
            "carteira" -> {
                p.ret(2f, 6f, 20f, 13f, 3f); p.linha(2f, 10f, 22f, 10f)
                p.ponto(16.5f, 15f, 1.3f)
            }
            "fone" -> {
                p.arco(12f, 14f, 8f, 180f, 180f)
                p.ret(2.5f, 13f, 4.5f, 7f, 2f)
                p.ret(17f, 13f, 4.5f, 7f, 2f)
            }
            "mic" -> {
                p.ret(9f, 2f, 6f, 12f, 3f)
                p.arco(12f, 11f, 7f, 0f, 180f)
                p.linha(12f, 18f, 12f, 22f)
            }
            "acessivel" -> {
                p.ponto(12f, 4.5f, 2f)
                p.linha(4f, 9.5f, 20f, 9.5f)
                p.caminho(listOf(12f to 9.5f, 12f to 15f, 9f to 21f))
                p.linha(12f, 15f, 15f, 21f)
            }
            else -> desenhar(canvas, "grid", cx, cy, tamanho, cor)
        }
    }

    /** Pincel no espaço 24x24: converte e desenha com traço redondo. */
    private class Pintor(
        private val canvas: Canvas,
        private val ox: Float,
        private val oy: Float,
        private val escala: Float,
        cor: Int
    ) {
        private val traco = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.9f * escala
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = cor
        }
        private val cheio = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = cor
        }

        private fun x(v: Float) = ox + v * escala
        private fun y(v: Float) = oy + v * escala

        fun linha(x1: Float, y1: Float, x2: Float, y2: Float) =
            canvas.drawLine(x(x1), y(y1), x(x2), y(y2), traco)

        fun circulo(cx: Float, cy: Float, r: Float, preencher: Boolean = false) =
            canvas.drawCircle(x(cx), y(cy), r * escala,
                if (preencher) cheio else traco)

        fun ponto(cx: Float, cy: Float, r: Float) =
            canvas.drawCircle(x(cx), y(cy), r * escala, cheio)

        fun elipse(cx: Float, cy: Float, rx: Float, ry: Float) =
            canvas.drawOval(RectF(x(cx - rx), y(cy - ry), x(cx + rx),
                y(cy + ry)), traco)

        fun ret(px: Float, py: Float, w: Float, h: Float, raio: Float) =
            canvas.drawRoundRect(RectF(x(px), y(py), x(px + w), y(py + h)),
                raio * escala, raio * escala, traco)

        fun retCheio(px: Float, py: Float, w: Float, h: Float, raio: Float) =
            canvas.drawRoundRect(RectF(x(px), y(py), x(px + w), y(py + h)),
                raio * escala, raio * escala, cheio)

        /** Arco: ângulos em graus, 0 = direita, sentido horário. */
        fun arco(cx: Float, cy: Float, r: Float, inicio: Float, varredura: Float) =
            canvas.drawArc(RectF(x(cx - r), y(cy - r), x(cx + r), y(cy + r)),
                inicio, varredura, false, traco)

        fun caminho(pontos: List<Pair<Float, Float>>) {
            if (pontos.size < 2) return
            val caminho = Path()
            caminho.moveTo(x(pontos[0].first), y(pontos[0].second))
            for (i in 1 until pontos.size)
                caminho.lineTo(x(pontos[i].first), y(pontos[i].second))
            canvas.drawPath(caminho, traco)
        }

        fun poligono(pontos: List<Pair<Float, Float>>) =
            caminhoFechado(pontos, cheio)

        fun poligonoContorno(pontos: List<Pair<Float, Float>>) =
            caminhoFechado(pontos, traco)

        private fun caminhoFechado(pontos: List<Pair<Float, Float>>, paint: Paint) {
            if (pontos.size < 3) return
            val caminho = Path()
            caminho.moveTo(x(pontos[0].first), y(pontos[0].second))
            for (i in 1 until pontos.size)
                caminho.lineTo(x(pontos[i].first), y(pontos[i].second))
            caminho.close()
            canvas.drawPath(caminho, paint)
        }

        /** Caminho já montado no espaço 24x24 (curvas). */
        fun caminhoLivre(caminho24: Path, preencher: Boolean) {
            val matriz = android.graphics.Matrix()
            matriz.setScale(escala, escala)
            matriz.postTranslate(ox, oy)
            val copia = Path(caminho24)
            copia.transform(matriz)
            canvas.drawPath(copia, if (preencher) cheio else traco)
        }

        /** Alto-falante dos ícones de volume (preenchido, como no SVG). */
        fun altoFalante() {
            poligono(listOf(11f to 5f, 6f to 9f, 2f to 9f, 2f to 15f,
                6f to 15f, 11f to 19f))
        }
    }
}

/** View de um símbolo nativo; a cor vem de fora (muda com a maré). */
internal class IconeView(
    context: Context,
    var nome: String,
    private val cor: () -> Int
) : View(context) {
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lado = minOf(width, height).toFloat()
        if (lado <= 0f) return
        runCatching {
            DesenhoIcone.desenhar(canvas, nome, width / 2f, height / 2f,
                lado, cor())
        }
    }
}

/**
 * Cache dos ícones de imagem vindos do PC (programas reais e
 * imagens enviadas): memória (até ~120) + disco no cache do app,
 * para a grade abrir com os ícones certos mesmo antes de o PC
 * responder. Falha (404/sem rede) fica marcada por alguns minutos
 * para não martelar o servidor a cada redesenho; quem chama mostra
 * o símbolo/inicial de reserva enquanto isso.
 */
internal object CacheIcones {
    private const val MAX_MEMORIA = 120
    private const val ESPERA_FALHA_MS = 5 * 60 * 1000L
    private val memoria = object : LinkedHashMap<String, Bitmap>(
        64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Bitmap>?
        ): Boolean = size > MAX_MEMORIA
    }
    private val falhas = HashMap<String, Long>()
    private val executor = Executors.newFixedThreadPool(3)
    @Volatile private var pasta: File? = null

    fun preparar(context: Context) {
        runCatching {
            if (pasta == null) {
                pasta = File(context.cacheDir, "icones").apply { mkdirs() }
            }
        }
    }

    /** Ícone já em memória, sem baixar (para desenhar na hora). */
    @Synchronized
    fun emMemoria(chave: String): Bitmap? = memoria[chave]

    /**
     * Entrega o ícone (memória -> disco -> rede) chamando [aoPronto]
     * na thread principal via [postar]. [baixar] roda fora da thread
     * principal e devolve os bytes ou null.
     */
    fun obter(
        chave: String,
        baixar: () -> ByteArray?,
        postar: (() -> Unit) -> Unit,
        aoPronto: (Bitmap?) -> Unit
    ) {
        emMemoria(chave)?.let { aoPronto(it); return }
        synchronized(this) {
            val falha = falhas[chave]
            if (falha != null &&
                System.currentTimeMillis() - falha < ESPERA_FALHA_MS) {
                aoPronto(null); return
            }
        }
        runCatching { executor.execute {
          try {
            var bitmap = lerDoDisco(chave)
            if (bitmap == null) {
                val bytes = runCatching { baixar() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    gravarNoDisco(chave, bytes)
                    bitmap = decodificar(bytes)
                }
            }
            if (bitmap != null) {
                synchronized(this) {
                    memoria[chave] = bitmap
                    falhas.remove(chave)
                }
            } else {
                synchronized(this) {
                    falhas[chave] = System.currentTimeMillis()
                }
            }
            val pronto = bitmap
            postar { runCatching { aoPronto(pronto) } }
          } catch (t: Throwable) {
            postar { runCatching { aoPronto(null) } }
          }
        } }
    }

    private fun arquivo(chave: String): File? {
        val dir = pasta ?: return null
        val resumo = MessageDigest.getInstance("SHA-1")
            .digest(chave.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$resumo.img")
    }

    private fun lerDoDisco(chave: String): Bitmap? {
        val arq = arquivo(chave) ?: return null
        if (!arq.isFile || arq.length() == 0L) return null
        return runCatching { decodificar(arq.readBytes()) }.getOrNull()
    }

    private fun gravarNoDisco(chave: String, bytes: ByteArray) {
        val arq = arquivo(chave) ?: return
        runCatching { arq.writeBytes(bytes) }
    }

    /** Decodifica limitando o lado maior (ícone não precisa de 1024px). */
    private fun decodificar(bytes: ByteArray): Bitmap? =
        runCatching { decodificarInterno(bytes) }.getOrNull()

    private fun decodificarInterno(bytes: ByteArray): Bitmap? {
        val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
        if (limites.outWidth <= 0 || limites.outHeight <= 0) return null
        var amostra = 1
        while (maxOf(limites.outWidth, limites.outHeight) / amostra > 256) {
            amostra *= 2
        }
        val opcoes = BitmapFactory.Options().apply { inSampleSize = amostra }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opcoes)
    }
}
