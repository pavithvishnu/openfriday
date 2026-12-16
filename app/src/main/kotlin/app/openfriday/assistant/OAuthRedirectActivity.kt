package app.openfriday.assistant

import androidx.activity.ComponentActivity
import android.content.Intent
import android.os.Bundle
import app.openfriday.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Receives app.openfriday://oauth/callback after an MCP server's browser sign-in, then returns to Connections. */
@AndroidEntryPoint
class OAuthRedirectActivity : ComponentActivity() {
    @Inject lateinit var mcp: McpRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let(mcp::completeFromRedirect)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_ROUTE, "connections"),
        )
        finish()
    }
}
