package com.mahady.jarvis

import java.text.DecimalFormat
import java.util.Locale
import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/** Deterministic offline calculations. No network or personal-data access. */
object JarvisOfflinePowers {
    private val numberFormat = DecimalFormat("#,##0.####")

    fun answer(raw: String): String? {
        val text = raw.lowercase(Locale.ROOT)
            .replace('০','0').replace('১','1').replace('২','2').replace('৩','3')
            .replace('৪','4').replace('৫','5').replace('৬','6').replace('৭','7')
            .replace('৮','8').replace('৯','9')
            .replace("×", " গুণ ").replace("x", " গুণ ")
            .replace("÷", " ভাগ ").replace("−", " বিয়োগ ")
            .replace(Regex("\\s+"), " ").trim()

        if (text in listOf("পাওয়ার", "powers", "অফলাইন পাওয়ার", "কি কি হিসাব করতে পারো")) {
            return "অফলাইনে যোগ, বিয়োগ, গুণ, ভাগ, শতাংশ, ছাড়, সরল সুদ ও EMI হিসাব করতে পারি। যেমন বলুন: ২৫ গুণ ৪ কত, ৫০০ এর ১০ শতাংশ কত, অথবা EMI ১০০০০০ ১২ ২৪।"
        }

        if (text.startsWith("শব্দ গণনা কর ") || text.startsWith("word count ")) {
            val body = text.substringAfter(if (text.startsWith("word count ")) "word count " else "শব্দ গণনা কর ").trim()
            if (body.isBlank()) return "যে লেখার শব্দ গুনতে চান, সেটি বলুন।"
            val words = body.split(Regex("\\s+")).count { it.isNotBlank() }
            val chars = body.count { !it.isWhitespace() }
            return "লেখাটিতে $words টি শব্দ এবং $chars টি অক্ষর আছে।"
        }
        if (text.startsWith("বয়স ") || text.startsWith("বয়স ") || text.startsWith("age ")) {
            val rawDate = text.substringAfter(' ').trim()
            val birth = parseDate(rawDate) ?: return "জন্মতারিখ দিন-মাস-বছর ফরম্যাটে বলুন। যেমন: বয়স ১৭-০৯-২০২৪।"
            val today = LocalDate.now()
            if (birth.isAfter(today)) return "জন্মতারিখ ভবিষ্যতের হতে পারে না।"
            val age = Period.between(birth, today)
            return "বয়স \${age.years} বছর, \${age.months} মাস এবং \${age.days} দিন।"
        }
        if (text.startsWith("দিনের পার্থক্য ") || text.startsWith("date difference ")) {
            val prefix = if (text.startsWith("date difference ")) "date difference " else "দিনের পার্থক্য "
            val dates = text.removePrefix(prefix).split(Regex("\\s+"))
            if (dates.size != 2) return "দুটি তারিখ দিন। যেমন: দিনের পার্থক্য ০১-০১-২০২৬ ৩১-১২-২০২৬।"
            val first = parseDate(dates[0])
            val second = parseDate(dates[1])
            if (first == null || second == null) return "তারিখ বুঝতে পারিনি। দিন-মাস-বছর ফরম্যাট ব্যবহার করুন।"
            return "দুই তারিখের ব্যবধান \${kotlin.math.abs(ChronoUnit.DAYS.between(first, second))} দিন।"
        }

        fun match(pattern: String) = Regex(pattern).find(text)
        match("(-?\\d+(?:\\.\\d+)?)\\s*(যোগ|প্লাস|plus|\\+)\\s*(-?\\d+(?:\\.\\d+)?)")?.let {
            return result("যোগফল", it.groupValues[1].toDouble() + it.groupValues[3].toDouble())
        }
        match("(-?\\d+(?:\\.\\d+)?)\\s*(বিয়োগ|বিয়োগ|মাইনাস|minus|-)\\s*(-?\\d+(?:\\.\\d+)?)")?.let {
            return result("বিয়োগফল", it.groupValues[1].toDouble() - it.groupValues[3].toDouble())
        }
        match("(-?\\d+(?:\\.\\d+)?)\\s*(গুণ|মাল্টিপ্লাই|multiply|\\*)\\s*(-?\\d+(?:\\.\\d+)?)")?.let {
            return result("গুণফল", it.groupValues[1].toDouble() * it.groupValues[3].toDouble())
        }
        match("(-?\\d+(?:\\.\\d+)?)\\s*(ভাগ|ডিভাইড|divide|/)\\s*(-?\\d+(?:\\.\\d+)?)")?.let {
            val divisor = it.groupValues[3].toDouble()
            return if (divisor == 0.0) "শূন্য দিয়ে ভাগ করা যায় না।"
            else result("ভাগফল", it.groupValues[1].toDouble() / divisor)
        }
        match("(-?\\d+(?:\\.\\d+)?)\\s*(?:টাকার)?\\s*(-?\\d+(?:\\.\\d+)?)\\s*(?:শতাংশ|পারসেন্ট|percent)\\s*(?:ছাড়|ডিসকাউন্ট|discount)")?.let {
            val price = it.groupValues[1].toDouble()
            val rate = it.groupValues[2].toDouble()
            val saved = price * rate / 100.0
            return "ছাড় " + fmt(saved) + " টাকা। ছাড়ের পর দাম " + fmt(price - saved) + " টাকা।"
        }
        match("(-?\\d+(?:\\.\\d+)?)\\s*(?:এর|টাকার|মধ্যে)?\\s*(-?\\d+(?:\\.\\d+)?)\\s*(?:শতাংশ|পারসেন্ট|percent)")?.let {
            return result("শতাংশের হিসাব", it.groupValues[1].toDouble() * it.groupValues[2].toDouble() / 100.0)
        }
        match("(?:সরল সুদ|simple interest)\\s+(-?\\d+(?:\\.\\d+)?)\\s+(-?\\d+(?:\\.\\d+)?)\\s+(-?\\d+(?:\\.\\d+)?)")?.let {
            val p = it.groupValues[1].toDouble()
            val rate = it.groupValues[2].toDouble()
            val years = it.groupValues[3].toDouble()
            if (p >= 0 && rate >= 0 && years >= 0) {
                val interest = p * rate * years / 100.0
                return "সরল সুদ " + fmt(interest) + " টাকা। মোট টাকা " + fmt(p + interest) + " টাকা।"
            }
        }
        match("(?:emi|ইএমআই)\\s+(-?\\d+(?:\\.\\d+)?)\\s+(-?\\d+(?:\\.\\d+)?)\\s+(-?\\d+(?:\\.\\d+)?)")?.let {
            val principal = it.groupValues[1].toDouble()
            val annualRate = it.groupValues[2].toDouble()
            val months = it.groupValues[3].toDouble().toInt()
            if (principal > 0 && annualRate >= 0 && months in 1..600) {
                val monthlyRate = annualRate / 1200.0
                val payment = if (monthlyRate == 0.0) principal / months else {
                    val factor = (1 + monthlyRate).pow(months)
                    principal * monthlyRate * factor / (factor - 1)
                }
                return "আনুমানিক মাসিক EMI " + fmt(payment) + " টাকা। মোট পরিশোধ " + fmt(payment * months) + " টাকা।"
            }
        }
        return null
    }


    private fun parseDate(value: String): LocalDate? {
        val normalized = value.replace('/', '-')
        val formats = listOf(
            DateTimeFormatter.ofPattern("d-M-yyyy"),
            DateTimeFormatter.ofPattern("yyyy-M-d")
        )
        for (format in formats) {
            try { return LocalDate.parse(normalized, format) } catch (_: DateTimeParseException) {}
        }
        return null
    }

    private fun result(label: String, value: Double): String =
        if (value.isFinite()) label + " " + fmt(value) + "।" else "হিসাবটি করা যায়নি।"

    private fun fmt(value: Double): String = numberFormat.format(value)
}
