package br.omn9.app

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.OpenableColumns
import android.util.Log
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileNotFoundException

/**
 * Rede de segurança da abertura (2.0.2).
 *
 * A 2.0/2.0.1 fechava na abertura no Galaxy do Eduardo sem mostrar
 * tela nenhuma: a falha acontecia fora do try/catch do onCreate
 * (thread de fundo, ciclo de vida ou inicializador de biblioteca
 * antes da Activity). Esta rede cobre os três:
 *
 * 1. [instalarRedeDeSeguranca] é a primeira coisa do onCreate.
 *    Erro em thread de fundo é registrado e NÃO derruba o app.
 *    Erro na thread principal abre [RecuperacaoActivity] (tela
 *    mínima, sem dependência nenhuma) com o erro visível, em vez
 *    de fechar em silêncio.
 * 2. O app não usa mais androidx.core/startup/profileinstaller:
 *    nenhum ContentProvider de biblioteca roda antes da tela.
 *    O provedor do APK de atualização é próprio
 *    ([ProvedorAtualizacao]).
 */
internal object RedeDeSeguranca {
    @Volatile private var instalada = false

    fun instalar(contexto: Context) {
        if (instalada) return
        instalada = true
        val app = contexto.applicationContext
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, erro ->
            Log.e("Omn9", "Erro nao tratado em ${thread.name}", erro)
            val principal = thread === android.os.Looper
                .getMainLooper().thread
            if (!principal) {
                // Thread de fundo (rede, descoberta, ícones): o app
                // continua de pé; quem chamou já tem caminho de
                // erro próprio ou tenta de novo.
                return@setDefaultUncaughtExceptionHandler
            }
            runCatching {
                val texto = erro.stackTraceToString().take(3000)
                app.getSharedPreferences("omn9-erro", Context.MODE_PRIVATE)
                    .edit().putString("ultimoErro", texto).apply()
                val intent = Intent(app, RecuperacaoActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("erro", texto)
                app.startActivity(intent)
            }
            // Encerra o processo quebrado para a recuperação abrir
            // limpa; sem isto o Android mostra o aviso de bug.
            runCatching { Process.killProcess(Process.myPid()) }
            anterior?.uncaughtException(thread, erro)
        }
    }
}

/**
 * Tela mínima de recuperação: só framework do Android, sem tema
 * próprio, sem rede, sem dado guardado. Mostra o erro (para o
 * Eduardo mandar foto) e dois caminhos: abrir o Omn9 de novo ou
 * limpar o guardado neste aparelho e abrir.
 */
class RecuperacaoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val erro = intent?.getStringExtra("erro")
            ?: getSharedPreferences("omn9-erro", MODE_PRIVATE)
                .getString("ultimoErro", null)
            ?: "Erro desconhecido na abertura."
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(64, 72, 64, 72)
            setBackgroundColor(0xFFF6E0C6.toInt())
        }
        coluna.addView(TextView(this).apply {
            text = "Omn9"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(0xFF4C2A18.toInt())
        })
        coluna.addView(TextView(this).apply {
            text = "O aplicativo encontrou um erro ao abrir. " +
                "Sua grade e seus atalhos continuam no PC. " +
                "Toque em Abrir o Omn9; se fechar de novo, toque " +
                "em Limpar e abrir."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFF4C2A18.toInt())
            setPadding(0, 28, 0, 28)
        })
        coluna.addView(Button(this).apply {
            text = "Abrir o Omn9"
            isAllCaps = false
            setOnClickListener { abrirPrincipal() }
        })
        coluna.addView(Button(this).apply {
            text = "Limpar e abrir"
            isAllCaps = false
            setOnClickListener {
                runCatching {
                    getSharedPreferences("omn9", MODE_PRIVATE)
                        .edit().clear().apply()
                    cacheDir.deleteRecursively()
                }
                abrirPrincipal()
            }
        })
        coluna.addView(TextView(this).apply {
            text = erro
            textSize = 11f
            setTextColor(0xFF6B4E39.toInt())
            setPadding(0, 36, 0, 0)
            setTextIsSelectable(true)
        })
        setContentView(ScrollView(this).apply { addView(coluna) })
    }

    private fun abrirPrincipal() {
        runCatching {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        finish()
    }
}

/**
 * Provedor próprio do APK de atualização baixado para o cache.
 * Substitui o FileProvider do androidx.core (2.0.2): sem ele, o
 * app não carrega nenhuma biblioteca AndroidX na abertura — nada
 * roda antes da primeira tela além do próprio Android.
 * Só serve arquivos dentro de cache/atualizacoes, somente leitura.
 */
class ProvedorAtualizacao : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun arquivo(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("sem contexto")
        val pasta = File(ctx.cacheDir, "atualizacoes").canonicalFile
        val nome = uri.lastPathSegment
            ?: throw FileNotFoundException("sem nome")
        val alvo = File(pasta, nome).canonicalFile
        if (alvo.parentFile != pasta || !alvo.isFile) {
            throw FileNotFoundException(nome)
        }
        return alvo
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("somente leitura")
        return ParcelFileDescriptor.open(
            arquivo(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val arq = runCatching { arquivo(uri) }.getOrNull()
        val colunas = projection ?: arrayOf(
            OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(colunas)
        if (arq != null) {
            cursor.addRow(colunas.map { coluna ->
                when (coluna) {
                    OpenableColumns.DISPLAY_NAME -> arq.name
                    OpenableColumns.SIZE -> arq.length()
                    else -> null
                }
            }.toTypedArray())
        }
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(
        uri: Uri, selection: String?, selectionArgs: Array<out String>?
    ): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        /** Uri content:// para o instalador do sistema ler o APK. */
        fun uriPara(arquivo: File): Uri = Uri.Builder()
            .scheme("content")
            .authority("br.omn9.app.fileprovider")
            .appendPath(arquivo.name)
            .build()
    }
}
