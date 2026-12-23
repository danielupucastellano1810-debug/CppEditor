package com.example.cppeditor

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.atomic.AtomicBoolean

class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val launchedMain = AtomicBoolean(false)

    private var animationFinished = false
    private var initFinished = false
    private var rootView: View? = null

    private val fallbackOpenRunnable = Runnable {
        initFinished = true
        tryOpenEditor()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        val root = findViewById<View>(R.id.splashRoot)
        rootView = root

        val logoView = findViewById<SplashLogoView>(R.id.splashLogoView)
        val tvAppName = findViewById<View>(R.id.tvAppName)
        val tvStudioCredit = findViewById<View>(R.id.tvStudioCredit)

        val density = resources.displayMetrics.density
        tvAppName.translationY = 6f * density
        tvStudioCredit.translationY = 6f * density

        // Tope de seguridad por si la carga en segundo plano tarda más de lo esperado
        handler.postDelayed(fallbackOpenRunnable, 4500L)

        // Precalienta recursos en segundo plano mientras corre la animación
        Thread {
            try {
                FileExplorerDialog.getSavedTreeUri(this)
            } catch (_: Throwable) {
                // Evita bloquear el arranque si falla la lectura inicial
            } finally {
                runOnUiThread {
                    initFinished = true
                    tryOpenEditor()
                }
            }
        }.start()

        logoView.startIntroAnimation {
            tvAppName.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            tvStudioCredit.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(90L)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            // Espera 1 segundo completo con la escena final antes de pasar al editor
            handler.postDelayed({
                animationFinished = true
                tryOpenEditor()
            }, 1000L)
        }
    }

    private fun tryOpenEditor() {
        if (!animationFinished || !initFinished) return
        val root = rootView ?: return
        fadeOutAndOpenEditor(root)
    }

    private fun fadeOutAndOpenEditor(root: View) {
        if (!launchedMain.compareAndSet(false, true)) return
        handler.removeCallbacks(fallbackOpenRunnable)

        root.animate()
            .alpha(0f)
            .setDuration(300L)
            .withEndAction {
                if (!isFinishing && !isDestroyed) {
                    startActivity(Intent(this, MainActivity::class.java))
                    @Suppress("DEPRECATION")
                    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                    finish()
                }
            }
            .start()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        rootView = null
        super.onDestroy()
    }
}
