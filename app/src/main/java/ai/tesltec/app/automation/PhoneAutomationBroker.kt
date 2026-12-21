package ai.tesltec.app.automation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri

fun interface PhoneActionApproval {
    /** Approval must be collected in visible UI immediately before the action. */
    fun approve(actionId: String, description: String): Boolean
}

/** Narrow Android automation surface. No Accessibility, shell, root or background control. */
class PhoneAutomationBroker(
    context: Context,
    private val approval: PhoneActionApproval
) {
    private val appContext = context.applicationContext

    fun openHttpsUrl(rawUrl: String): Boolean {
        val uri = Uri.parse(rawUrl)
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank())
        require(uri.userInfo == null)
        check(approval.approve("phone.open_url", "باز کردن لینک امن در مرورگر: ${uri.host}"))
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        check(intent.resolveActivity(appContext.packageManager) != null) { "مرورگر سازگار پیدا نشد." }
        appContext.startActivity(intent)
        return true
    }

    fun shareText(text: String, title: String = "اشتراک‌گذاری از Tesltec"): Boolean {
        require(text.isNotBlank() && text.length <= MAX_SHARE_CHARS)
        check(approval.approve("phone.share_text", "اشتراک‌گذاری متن انتخاب‌شده"))
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_TITLE, title.take(80))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun copyText(text: String): Boolean {
        require(text.length <= MAX_SHARE_CHARS)
        check(approval.approve("phone.copy_text", "کپی متن در کلیپ‌بورد"))
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Tesltec", text))
        return true
    }

    companion object { private const val MAX_SHARE_CHARS = 100_000 }
}
