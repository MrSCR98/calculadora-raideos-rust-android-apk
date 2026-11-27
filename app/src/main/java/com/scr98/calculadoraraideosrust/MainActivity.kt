package com.scr98.calculadoraraideosrust

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import kotlin.math.max

// Dirección ficticia con la que la app "sirve" tu web. No sale a internet.
private const val DOMINIO = "appassets.androidplatform.net"

// Color bajo la barra de arriba (hora, batería). Pon "#121212" o "" para que lo decida el sistema.
private const val COLOR_BARRA_SUPERIOR = "#dc7702"

// Color bajo la barra de gestos (abajo). Pon un color o "" para que lo decida el sistema.
private const val COLOR_BARRA_GESTOS = ""

// Cómo se ven los iconos de las barras (hora, batería, rayita de gestos)
private enum class Iconos { BLANCOS, NEGROS, AUTOMATICO }

// ELIGE aquí: Iconos.BLANCOS, Iconos.NEGROS o Iconos.AUTOMATICO
private val ICONOS_BARRA_SUPERIOR = Iconos.BLANCOS
private val ICONOS_BARRA_GESTOS = Iconos.AUTOMATICO

// Devuelve true si los iconos deben ser oscuros, false si deben ser claros,
// o null si no hay que tocar nada (modo automático sin color elegido).
private fun iconosOscuros(opcion: Iconos, color: Int?): Boolean? = when (opcion) {
    Iconos.BLANCOS -> false
    Iconos.NEGROS -> true
    // 0.179 es el punto donde negro y blanco tienen el mismo contraste:
    // por encima de él se ven mejor los iconos oscuros
    Iconos.AUTOMATICO -> color?.let { ColorUtils.calculateLuminance(it) > 0.179 }
}

class MainActivity : AppCompatActivity() {

    private lateinit var visorWeb: WebView

    // Colores elegidos para las barras (null = que decida el sistema)
    private var colorSuperior: Int? = null
    private var colorGestos: Int? = null

    // Clase de Google que abre archivos de "assets" y les pone su tipo automáticamente
    private val manejadorAssets by lazy { WebViewAssetLoader.AssetsPathHandler(this) }

    // Respuesta pendiente del selector de archivos (<input type="file">)
    private var respuestaArchivos: ValueCallback<Array<Uri>>? = null

    private val selectorArchivos =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { resultado ->
            respuestaArchivos?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(resultado.resultCode, resultado.data)
            )
            respuestaArchivos = null
        }

    // Aplica el color de los iconos de las barras según lo que hayas elegido arriba.
    // Se llama varias veces porque el sistema puede cambiarlos por su cuenta.
    private fun aplicarIconos() {
        val control = WindowCompat.getInsetsController(window, window.decorView)
        iconosOscuros(ICONOS_BARRA_SUPERIOR, colorSuperior)?.let {
            control.isAppearanceLightStatusBars = it
        }
        iconosOscuros(ICONOS_BARRA_GESTOS, colorGestos)?.let {
            control.isAppearanceLightNavigationBars = it
        }
        // Diagnóstico: en Logcat (filtro "Iconos") muestra qué valor tiene la barra de arriba.
        // Puedes borrar esta línea cuando todo funcione.
        Log.d("Iconos", "arriba iconos oscuros = ${control.isAppearanceLightStatusBars}")
    }

    // Busca en assets el archivo que pide la página
    private fun servirArchivo(path: String): WebResourceResponse {
        val ruta = path.trim('/')

        // "/" -> index.html | "/about" -> about, about/index.html o about.html
        val candidatos = if (ruta.isEmpty()) listOf("index.html")
        else listOf(ruta, "$ruta/index.html", "$ruta.html")

        for (archivo in candidatos) {
            manejadorAssets.handle(archivo)?.let { return it }
        }

        // Página 404 del proyecto, si existe
        manejadorAssets.handle("404.html")?.let {
            return WebResourceResponse(it.mimeType, it.encoding, 404, "Not Found", null, it.data)
        }

        // Ruta sin extensión que no existe (React/Vue con router): damos index.html
        if (!ruta.substringAfterLast('/').contains('.')) {
            manejadorAssets.handle("index.html")?.let { return it }
        }

        return WebResourceResponse(
            "text/plain", "utf-8", 404, "Not Found", null,
            ByteArrayInputStream("404".toByteArray())
        )
    }

    // JavaScript tiene que estar activo para que funcione tu web. Solo se carga contenido
    // propio de "assets", y los enlaces externos se abren en el navegador del móvil.
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        // Pantalla completa moderna. Debe ir antes de super.onCreate (igual que en Tauri).
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        colorSuperior = COLOR_BARRA_SUPERIOR.takeIf { it.isNotEmpty() }?.toColorInt()
        colorGestos = COLOR_BARRA_GESTOS.takeIf { it.isNotEmpty() }?.toColorInt()

        visorWeb = WebView(this)
        colorSuperior?.let { visorWeb.setBackgroundColor(it) }   // evita un destello blanco al cargar

        // Rellenos de color que se colocan bajo las barras del sistema.
        // Si no hay color se quedan transparentes y se ve lo que decida el sistema.
        val rellenoSuperior = View(this)
        val rellenoInferior = View(this)
        colorSuperior?.let { rellenoSuperior.setBackgroundColor(it) }
        colorGestos?.let { rellenoInferior.setBackgroundColor(it) }

        // Contenedor: la web va dentro y los rellenos de color pegados a los bordes de la pantalla
        val contenedor = FrameLayout(this)
        contenedor.addView(
            visorWeb,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        contenedor.addView(
            rellenoSuperior,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.TOP)
        )
        contenedor.addView(
            rellenoInferior,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM)
        )
        setContentView(contenedor)

        // Quita el velo oscuro que Android puede poner sobre la barra de gestos
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        // Color de los iconos de las barras
        aplicarIconos()

        // Mide las barras del sistema y el teclado: la web deja ese hueco libre
        // y los rellenos de color ocupan el hueco de cada barra
        ViewCompat.setOnApplyWindowInsetsListener(contenedor) { _, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val teclado = insets.getInsets(WindowInsetsCompat.Type.ime())

            val parametrosWeb = visorWeb.layoutParams as FrameLayout.LayoutParams
            parametrosWeb.setMargins(
                barras.left, barras.top, barras.right, max(barras.bottom, teclado.bottom)
            )
            visorWeb.layoutParams = parametrosWeb

            rellenoSuperior.layoutParams = rellenoSuperior.layoutParams.apply { height = barras.top }
            rellenoInferior.layoutParams = rellenoInferior.layoutParams.apply { height = barras.bottom }

            aplicarIconos()   // vuelve a poner tus iconos cada vez que cambian las barras
            insets
        }

        val cargador = WebViewAssetLoader.Builder()
            .setDomain(DOMINIO)
            .addPathHandler("/") { ruta -> servirArchivo(ruta) }
            .build()

        visorWeb.webViewClient = object : WebViewClient() {
            // Cada archivo que pide la web se busca en assets
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                cargador.shouldInterceptRequest(request.url)

            // Enlaces a otras webs (y mailto:, tel:...): se abren fuera de la app
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == DOMINIO) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                    // El móvil no tiene ninguna app que abra ese enlace: lo ignoramos
                }
                return true
            }

            // Si Android mata el navegador interno por falta de memoria, reiniciamos la pantalla
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                val reinicio = Intent(this@MainActivity, MainActivity::class.java)
                finish()
                startActivity(reinicio)
                return true
            }
        }

        // alert(), confirm() y prompt() usan los diálogos por defecto de Android.
        // Añadimos el selector de archivos (<input type="file">).
        visorWeb.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                respuestaArchivos?.onReceiveValue(null)   // cancela una petición anterior pendiente
                respuestaArchivos = filePathCallback
                return try {
                    selectorArchivos.launch(fileChooserParams.createIntent())
                    true
                } catch (_: ActivityNotFoundException) {
                    respuestaArchivos = null
                    false
                }
            }
        }

        visorWeb.settings.javaScriptEnabled = true
        visorWeb.settings.domStorageEnabled = true                  // localStorage
        visorWeb.settings.mediaPlaybackRequiresUserGesture = false  // audio y vídeo sin tocar antes
        visorWeb.settings.allowFileAccess = false
        visorWeb.settings.allowContentAccess = false

        // Depuración con chrome://inspect solo en builds de prueba, no en el APK firmado
        val esDebug = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(esDebug)

        // Si hay un estado guardado lo restauramos; si no, o si falla, cargamos la página principal
        val restaurado = savedInstanceState != null && visorWeb.restoreState(savedInstanceState) != null
        if (!restaurado) visorWeb.loadUrl("https://$DOMINIO/")

        // Botón atrás: retrocede por el historial. Si no hay más, deja que Android decida
        // (cerrar o mandar la app a segundo plano), como hace Tauri.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (visorWeb.canGoBack()) {
                    visorWeb.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    // Pausa y reanuda el WebView con la pantalla (detiene temporizadores y audio en segundo plano)
    override fun onPause() {
        visorWeb.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        visorWeb.onResume()
        aplicarIconos()
        window.decorView.post { aplicarIconos() }   // una segunda vez, cuando el sistema ya terminó de pintar
    }

    // Al recuperar el foco (por ejemplo, tras bajar la barra de notificaciones)
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            aplicarIconos()
            window.decorView.post { aplicarIconos() }
        }
    }

    // Al cambiar el tema claro u oscuro del móvil
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        aplicarIconos()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        visorWeb.saveState(outState)
    }

    // Libera la memoria del navegador al cerrar la pantalla
    override fun onDestroy() {
        (visorWeb.parent as? ViewGroup)?.removeView(visorWeb)
        visorWeb.destroy()
        super.onDestroy()
    }
}