package com.sfl.browser.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import com.google.android.material.appbar.MaterialToolbar
import com.sfl.browser.R
import com.sfl.browser.data.DeveloperAccess
import com.sfl.browser.overview.CowFeedActivity

/** Entry point for experimental tools. Each destination must also check the gate. */
class DebugOptionsActivity : PaletteActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!DeveloperAccess.available(this)) {
            finish()
            return
        }
        setContentView(R.layout.activity_settings_info)
        SystemBarInsets.apply(window, findViewById(R.id.settingsInfoRoot))
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setTitle(R.string.debug_options_title)
        toolbar.setNavigationOnClickListener { finish() }
        val content = findViewById<LinearLayout>(R.id.settingsInfoContent)
        layoutInflater.inflate(R.layout.settings_debug_options, content)
        findViewById<Button>(R.id.debugCowFeed).setOnClickListener {
            if (DeveloperAccess.available(this)) startActivity(Intent(this, CowFeedActivity::class.java))
        }
        NativeFont.apply(content)
        toolbar.post { NativeFont.apply(toolbar) }
    }

    override fun onResume() {
        super.onResume()
        if (!DeveloperAccess.available(this)) finish()
    }
}
