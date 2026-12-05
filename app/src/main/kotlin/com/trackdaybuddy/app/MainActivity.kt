package com.trackdaybuddy.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trackdaybuddy.app.theme.Figures
import com.trackdaybuddy.app.theme.TrackdayTheme

/** Foundation proof: Compose + Material 3 build, install and theme. Replaced by the app shell. */
public class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrackdayTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.padding(24.dp)) {
                        Text("1:31.84", style = Figures.Hero)
                        Text("1:48.10", style = Figures.Large)
                        Text("Material 3 is wired in.", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
