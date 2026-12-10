package online.velozen.spendvault.sms.deliver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import online.velozen.spendvault.util.AppLog

/**
 * `WAP_PUSH_DELIVER` (MMS notification) — required for the default SMS role (SPEC MSG-2).
 *
 * STUB: MMS download/display is P1 (MSG-12). The system MMS service still downloads and stores
 * MMS for some OEMs; on others MMS will not be retrieved until P1 lands. Logged only.
 */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AppLog.i("MmsWapPushReceiver: MMS push received (type=${intent.type}); MMS handling not implemented yet")
    }
}
