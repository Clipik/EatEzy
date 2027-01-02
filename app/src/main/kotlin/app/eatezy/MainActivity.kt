package app.eatezy

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.eatezy.ui.AppRoot
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as App).repository
        setContent { AppRoot(repo) }
        // A recreated activity gets its old intent again; the code in it is already used.
        if (savedInstanceState == null) handle(intent)
        // The "AI is counting…" notification keeps recognition alive in the background; Android 13+
        // hides it unless allowed. Asked once: the system won't show the dialog again after a "no".
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && savedInstanceState == null &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    public override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** The morning notification opens the "when did you wake up?" dialog, the site's button connects the AI. */
    private fun handle(intent: android.content.Intent?) {
        val repo = (application as App).repository
        // Opened again from the recent apps list: the same link, long used.
        val fromHistory = intent != null && intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        intent?.data?.takeIf { it.scheme == "eatezy" && !fromHistory }?.getQueryParameter("code")?.let(repo::offerConnect)
        intent?.data = null
        if (intent?.getBooleanExtra(SleepReminders.EXTRA_WAKE, false) != true) return
        intent.removeExtra(SleepReminders.EXTRA_WAKE)
        lifecycleScope.launch { repo.askWake() }
    }
}
