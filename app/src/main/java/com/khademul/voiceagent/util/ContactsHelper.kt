package com.khademul.voiceagent.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

object ContactsHelper {
    /** READ_CONTACTS পারমিশন আছে কিনা — LOOKUP_CONTACT টুলের স্পষ্ট এরর মেসেজের জন্য। */
    fun canReadContacts(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Exact -> contains -> lightweight Levenshtein fuzzy matching for spoken names. */
    fun findPhoneNumber(context: Context, queryName: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val target = queryName.trim().lowercase()
        if (target.isEmpty()) return null
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        ) ?: return null
        var partial: String? = null
        var bestFuzzy: Pair<Int, String>? = null
        cursor.use {
            while (it.moveToNext()) {
                val n = it.getString(0)?.trim()?.lowercase().orEmpty()
                val num = it.getString(1)?.trim().orEmpty()
                if (num.isEmpty()) continue
                if (n == target) return num
                if (partial == null && n.contains(target)) partial = num
                val dist = levenshtein(target, n.take(target.length + 3))
                if (dist <= 2 && (bestFuzzy == null || dist < bestFuzzy!!.first)) {
                    bestFuzzy = dist to num
                }
            }
        }
        return partial ?: bestFuzzy?.second
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val cur = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = cur
            }
        }
        return dp[b.length]
    }

    fun placeCall(context: Context, nameOrNumber: String): Boolean = placeCall(context, nameOrNumber, null)

    /**
     * Places a call, optionally on a specific SIM (0 = SIM 1, 1 = SIM 2).
     * Uses TelecomManager phone accounts when READ_PHONE_STATE is granted;
     * falls back to plain dialer if the device does not honour the account extra.
     */
    fun placeCall(context: Context, nameOrNumber: String, simIndex: Int?): Boolean {
        val number = if (nameOrNumber.any { it.isDigit() }) nameOrNumber.filter { it.isDigit() || it == '+' } else findPhoneNumber(context, nameOrNumber) ?: return false
        val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (hasCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (simIndex != null && hasCall) {
                getPhoneAccount(context, simIndex)?.let { putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
            }
        }
        return try { context.startActivity(intent); true } catch (_: Exception) { false }
    }

    /** Returns the TelecomManager account handle for a SIM slot, or null if unavailable. */
    fun getPhoneAccount(context: Context, simIndex: Int): android.telecom.PhoneAccountHandle? {
        return try {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return null
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val accounts = tm.callCapablePhoneAccounts ?: return null
            if (simIndex in 0 until accounts.size) accounts[simIndex] else null
        } catch (_: Exception) { null }
    }

    /** Human label for a SIM slot, e.g. "SIM 1 (Grameenphone)" — falls back to "SIM 1". */
    fun simLabel(context: Context, simIndex: Int): String {
        val acc = getPhoneAccount(context, simIndex) ?: return "SIM ${simIndex + 1}"
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val label = tm.getPhoneAccount(acc)?.label?.toString().orEmpty()
            if (label.isNotBlank()) "SIM ${simIndex + 1} ($label)" else "SIM ${simIndex + 1}"
        } catch (_: Exception) { "SIM ${simIndex + 1}" }
    }

    fun sendSms(context: Context, nameOrNumber: String, message: String): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return false
        val number = if (nameOrNumber.any { it.isDigit() }) nameOrNumber.filter { it.isDigit() || it == '+' } else findPhoneNumber(context, nameOrNumber) ?: return false
        return try {
            @Suppress("DEPRECATION") val sms = SmsManager.getDefault()
            sms.sendMultipartTextMessage(number, null, sms.divideMessage(message), null, null); true
        } catch (_: Exception) { false }
    }
}
