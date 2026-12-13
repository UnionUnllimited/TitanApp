package com.titanvps.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Both launcher aliases finish here. The singleTask MainActivity remains open when icons change. */
class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }
}
