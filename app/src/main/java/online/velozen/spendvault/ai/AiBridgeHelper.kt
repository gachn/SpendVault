package online.velozen.spendvault.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import online.velozen.spendvault.util.AppLog

object AiBridgeHelper {
    /**
     * The prompt text most recently placed on the clipboard by [copyAndLaunch].
     * The clipboard watcher in SpendLensRoot skips this so the prompt's own JSON
     * schema example is never misread as an AI response.
     */
    @Volatile
    var lastCopiedPrompt: String? = null
        private set

    fun copyAndLaunch(context: Context, promptText: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("CleanSMS AI Prompt", promptText)
            clipboard.setPrimaryClip(clip)
            lastCopiedPrompt = promptText
            AppLog.aiPrompt("clipboard_teach", "manual", promptText)
            AppLog.aiSkipped("pattern_teach", "clipboard_fallback_user_will_paste_response")
            Toast.makeText(
                context,
                "Prompt copied! Paste it into your AI app, then copy the reply back here.",
                Toast.LENGTH_LONG,
            ).show()
        } catch (e: Exception) {
            AppLog.e("copyAndLaunch failed", AppLog.TAG_AI, e)
            Toast.makeText(context, "Could not copy prompt", Toast.LENGTH_SHORT).show()
        }
    }
}
