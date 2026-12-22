package com.example.cppeditor

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.app.AppCompatActivity

class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var launchedMain = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        val root = findViewById<View>(R.id.splashRoot)
        val logoView = findViewById<SplashLogoView>(R.id.splashLogoView)
        val tvAppName = findViewById<View>(R.id.tvAppName)
        val tvStudioCredit = findViewById<View>(R.id.tvStudioCredit)

        tvStudioCredit.translationY = 6f * resources.displayMetrics.density

        // Precalienta en segundo plano mientras corre la intro
        Thread {
            FileExplorerDialog.getSavedTreeUri(this)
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

            handler.postDelayed({
                fadeOutAndOpenEditor(root)
            }, 680L)
        }
    }

    private fun fadeOutAndOpenEditor(root: View) {
        if (launchedMain) return
        launchedMain = true

        root.animate()
            .alpha(0f)
            .setDuration(300L)
            .withEndAction {
                if (!isFinishing) {
                    startActivity(Intent(this, MainActivity::class.java))
                    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                    finish()
                }
            }
            .start()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
