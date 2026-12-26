package com.harugon.trode.backup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import com.harugon.trode.MainActivity

/**
 * アプリを再起動する（復元を当てるため）
 *
 * 別のプロセス（:restart）で動き、元のプロセスを終わらせてから画面を開き直す。
 * 元のプロセスの中から自分を終わらせると、画面を開き直す依頼が届かないことがあるため。
 */
class RestartActivity : Activity() {

    companion object {
        private const val EXTRA_PID = "pid"

        /** 今のプロセスを終わらせて、アプリを開き直す */
        fun restart(context: Context) {
            val intent = Intent(context, RestartActivity::class.java)
                .putExtra(EXTRA_PID, Process.myPid())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        if (pid > 0) Process.killProcess(pid)
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
        Runtime.getRuntime().exit(0)
    }
}
