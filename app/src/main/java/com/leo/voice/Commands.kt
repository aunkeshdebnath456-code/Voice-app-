package com.leo.voice

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract

object Commands {

    private val digitWords = mapOf(
        "zero" to "0", "oh" to "0",
        "one" to "1", "two" to "2", "three" to "3", "four" to "4",
        "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9"
    )

    fun run(ctx: Context, raw: String) {
        var t = raw.lowercase().trim()
        t = t.replace(Regex("^(hi |hey |hello )?leo\\s*"), "")
        t = t.replace(Regex("^please\\s+"), "").trim()
        if (t.isEmpty()) return

        VoiceService.last = "Heard: $t"
        val acc = ControlService.instance

        fun needAcc(block: (ControlService) -> Unit) {
            if (acc == null) {
                VoiceService.last = "Heard: $t\n(Turn on Accessibility first)"
            } else {
                block(acc)
            }
        }

        val ytMatch = Regex("^(?:search |find |play )?(.+?) on youtube$").find(t)

        try {
            when {
                t == "go back" || t == "back" -> needAcc { it.back() }
                t == "home" || t == "go home" || t == "go to home" -> needAcc { it.home() }
                t == "recent apps" || t == "recents" || t == "recent" -> needAcc { it.recents() }
                t == "notifications" || t == "open notifications" -> needAcc { it.notifications() }
                t == "lock" || t == "lock screen" || t == "lock phone" -> needAcc { it.lock() }
                t == "scroll down" || t == "down" -> needAcc { it.scroll(true) }
                t == "scroll up" || t == "up" -> needAcc { it.scroll(false) }
                t == "enter" || t == "press enter" || t == "search it" -> needAcc { it.pressEnter() }

                t.startsWith("type ") -> needAcc { it.typeText(t.removePrefix("type ")) }
                t.startsWith("write ") -> needAcc { it.typeText(t.removePrefix("write ")) }

                t.startsWith("click ") -> needAcc { it.clickText(t.removePrefix("click ")) }
                t.startsWith("tap ") -> needAcc { it.clickText(t.removePrefix("tap ")) }
                t.startsWith("touch ") -> needAcc { it.clickText(t.removePrefix("touch ")) }
                t.startsWith("press ") -> needAcc { it.clickText(t.removePrefix("press ")) }

                t.startsWith("open ") -> openApp(ctx, t.removePrefix("open "))
                t.startsWith("call ") -> call(ctx, t.removePrefix("call "))

                ytMatch != null -> youtube(ctx, ytMatch.groupValues[1])
                t.startsWith("youtube ") -> youtube(ctx, t.removePrefix("youtube "))
                t.startsWith("play ") -> youtube(ctx, t.removePrefix("play "))

                t.startsWith("search for ") -> web(ctx, t.removePrefix("search for "))
                t.startsWith("search ") -> web(ctx, t.removePrefix("search "))
                t.startsWith("google ") -> web(ctx, t.removePrefix("google "))

                else -> VoiceService.last = "Heard: $t\n(I do not know this command)"
            }
        } catch (e: Exception) {
            VoiceService.last = "Error: ${e.message}"
        }
    }

    private fun go(ctx: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val c: Context = ControlService.instance ?: ctx
        if (ControlService.instance == null) {
            VoiceService.last += "\n(Accessibility is OFF, Android may block this. Do step 3.)"
        }
        try {
            c.startActivity(intent)
        } catch (e: Exception) {
            VoiceService.last = "Could not open: ${e.message}"
        }
    }

    private fun norm(s: String) = s.lowercase().replace(" ", "").replace("'", "")

    private fun openApp(ctx: Context, name: String) {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0)
        val q = norm(name)
        val exact = apps.firstOrNull { norm(it.loadLabel(pm).toString()) == q }
        val partial = apps.firstOrNull { norm(it.loadLabel(pm).toString()).contains(q) }
        val match = exact ?: partial
        if (match == null) {
            VoiceService.last = "App not found: $name"
            return
        }
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
        if (launch == null) {
            VoiceService.last = "Cannot open: $name"
            return
        }
        go(ctx, launch)
    }

    private fun digitsFromWords(text: String): String? {
        val parts = text.trim().split(Regex("\\s+"))
        val sb = StringBuilder()
        for (p in parts) {
            val d = digitWords[p] ?: (if (p.all { it.isDigit() }) p else null)
            if (d == null) return null
            sb.append(d)
        }
        return if (sb.length >= 5) sb.toString() else null
    }

    private fun lookupContact(ctx: Context, name: String): String? {
        val rows = ArrayList<Pair<String, String>>()
        val cur = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        ) ?: return null
        while (cur.moveToNext()) {
            val n = cur.getString(0)?.lowercase() ?: continue
            val num = cur.getString(1) ?: continue
            rows.add(Pair(n, num))
        }
        cur.close()
        val q = name.trim()
        val exact = rows.firstOrNull { it.first == q }
        val partial = rows.firstOrNull { it.first.contains(q) }
        return (exact ?: partial)?.second
    }

    private fun call(ctx: Context, target: String) {
        val number = digitsFromWords(target) ?: lookupContact(ctx, target)
        if (number == null) {
            VoiceService.last = "Contact not found: $target"
            return
        }
        go(ctx, Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))))
    }

    private fun youtube(ctx: Context, q: String) {
        go(
            ctx,
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))
            )
        )
    }

    private fun web(ctx: Context, q: String) {
        go(
            ctx,
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))
            )
        )
    }
}
