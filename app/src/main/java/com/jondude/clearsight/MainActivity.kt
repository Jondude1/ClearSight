package com.jondude.clearsight

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.jondude.clearsight.service.CalendarReader
import com.jondude.clearsight.ui.ClearSightApp
import com.jondude.clearsight.update.Updater
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ClearSightApp() }
    }

    override fun onResume() {
        super.onResume()
        CalendarReader.refresh(this)
        // Quietly look for a newer release; the banner shows if there is one.
        lifecycleScope.launch { Updater.check() }
    }
}
