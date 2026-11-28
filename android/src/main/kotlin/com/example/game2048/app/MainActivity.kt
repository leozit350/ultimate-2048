package com.example.game2048.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import com.example.game2048.app.persistence.SaveStore
import com.example.game2048.app.ui.Game2048App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = SaveStore(applicationContext)
        setContent {
            Game2048App(store)
        }
    }
}
