package com.khademul.voiceagent.util

import java.util.regex.Pattern

/**
 * Lightweight regex extractor for OTPs, phone numbers, emails, and URLs.
 */
object EntityDetector {
    data class DetectedEntities(
        val otp: String? = null,
        val phone: String? = null,
        val url: String? = null,
        val email: String? = null
    ) {
        fun hasAny() = otp != null || phone != null || url != null || email != null
    }

    fun detect(text: String): DetectedEntities {
        val otpM = Pattern.compile("(?i)(?:otp|code|কোড)[^\\d]{0,12}(\\d{4,8})").matcher(text)
        val phoneM = Pattern.compile("(\\+?8801\\d{9}|01\\d{9})").matcher(text)
        val urlM = Pattern.compile("(https?://\\S+)").matcher(text)
        val emailM = Pattern.compile("([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})").matcher(text)
        return DetectedEntities(
            otp = if (otpM.find()) otpM.group(1) else null,
            phone = if (phoneM.find()) phoneM.group(1) else null,
            url = if (urlM.find()) urlM.group(1) else null,
            email = if (emailM.find()) emailM.group(1) else null
        )
    }
}
