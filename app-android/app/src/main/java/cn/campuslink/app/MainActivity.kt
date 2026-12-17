package cn.campuslink.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import cn.campuslink.app.ui.AppRoot
import cn.campuslink.app.ui.theme.CampusLinkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CampusLinkTheme {
                AppRoot(app = application as CampusLinkApp)
            }
        }
    }
}
