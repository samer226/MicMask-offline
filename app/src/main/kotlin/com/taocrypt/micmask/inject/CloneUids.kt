package com.taocrypt.micmask.inject

/**
 * Pure rules for the uids of cloned apps (no Android API, no tr(), JVM unit tests in CloneUidsTest).
 *
 * Android multi-user: uid = userId × 100000 + appId; the same package has the same appId but another uid in the main space and in clone users (MIUI dual apps user 999,
 * AOSP 14 clone profile, ColorOS / vivo clone users and so on).
 * In "Chosen apps" mode AudioMixingRule matches the uid exactly, so the uids of the clone users have to be added to the rule.
 * Virtual-space clones (Parallel Space and the like, running inside a host process) are not system users and are not handled here.
 */
object CloneUids {
    /** AOSP UserHandle.PER_USER_RANGE */
    const val PER_USER_RANGE = 100000
    /** AOSP Process.FIRST_APPLICATION_UID / LAST_APPLICATION_UID */
    const val FIRST_APP_ID = 10000
    const val LAST_APP_ID = 19999
    /** At most this many clone uids "found only while recording" are added per voice-changing session (so that something unusual can't cause endless re-takeovers) */
    const val MAX_RUNTIME_ADDS = 8

    fun appId(uid: Int): Int = uid % PER_USER_RANGE
    fun userId(uid: Int): Int = uid / PER_USER_RANGE
    fun uidOf(userId: Int, appId: Int): Int = userId * PER_USER_RANGE + appId % PER_USER_RANGE

    /** appId of an ordinary third-party app (system uids, isolated process uids 99000+ and so on don't count) */
    fun isAppUid(uid: Int): Boolean = uid >= 0 && appId(uid) in FIRST_APP_ID..LAST_APP_ID

    /**
     * Parses the output of `pm list users` / `cmd user list` into user ids.
     * Example: "Users:\n\tUserInfo{0:Owner:c13} running\n\tUserInfo{999:XSpace:801010} running" → [0, 999]
     */
    fun parsePmUsers(text: String): List<Int> =
        Regex("""UserInfo\{(\d+):""").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()

    /**
     * Merge: keeps the order of [base], then appends the uids of [extra] that aren't in it yet, in order of appearance.
     */
    fun merge(base: IntArray, extra: Collection<Int>): IntArray {
        val out = LinkedHashSet<Int>()
        base.forEach { out += it }
        extra.forEach { out += it }
        return out.toIntArray()
    }

    /**
     * Whether uid [u] seen in a recording session is a clone of one of the targets (same appId, uid not in the rule yet).
     * [targetAppIds] = appIds of the target packages; [excluded] = our own uids (injection process / MicMask app / recording identity).
     */
    fun isNewClone(u: Int, targetUids: IntArray, targetAppIds: Set<Int>, excluded: Set<Int>): Boolean =
        isAppUid(u) && u !in targetUids && u !in excluded && appId(u) in targetAppIds

    // ---- round5: users ticked one by one ----
    /** Kind of user: main space / app clone / work profile / other user */
    const val KIND_MAIN = 0
    const val KIND_CLONE = 1
    const val KIND_WORK = 2
    const val KIND_OTHER = 3
    /** AOSP UserInfo.FLAG_MANAGED_PROFILE */
    const val FLAG_MANAGED_PROFILE = 0x20

    /**
     * Kind of user (for the label on screen): [type] = UserInfo.userType (API 30+, such as android.os.usertype.profile.CLONE / .MANAGED, may be empty),
     * [flags] = UserInfo.flags (0 if unknown), [name] = UserInfo.name. [main] = the user the app itself runs in.
     * The dual-app user of MIUI / ColorOS / vivo is mostly 999 (named XSpace or similar, without the CLONE type): recognized by id and name.
     */
    fun userKind(id: Int, main: Int, flags: Int, type: String?, name: String?): Int {
        if (id == main) return KIND_MAIN
        val t = type.orEmpty().uppercase()
        // The type comes first (API 30+); flags / id / name only without a type
        if (t.contains("CLONE")) return KIND_CLONE
        if (t.contains("MANAGED") || (flags and FLAG_MANAGED_PROFILE) != 0) return KIND_WORK
        if (id == 999) return KIND_CLONE
        val n = name.orEmpty()
        if (Regex("(?i)clone|xspace|dual|twin|parallel|分身|双开|应用多开").containsMatchIn(n)) return KIND_CLONE
        if (Regex("(?i)work|工作").containsMatchIn(n)) return KIND_WORK
        return KIND_OTHER
    }

    /** Each user in `pm list users`: (id, name, flags); flags are hexadecimal, 0 if they can't be parsed */
    fun parsePmUserInfos(text: String): List<Triple<Int, String, Int>> =
        Regex("""UserInfo\{(\d+):([^:}]*):([0-9a-fA-F]+)\}""").findAll(text).mapNotNull { m ->
            val id = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            Triple(id, m.groupValues[2], m.groupValues[3].toLongOrNull(16)?.toInt() ?: 0)
        }.distinctBy { it.first }.toList()

    /** Whether this uid is within the users of "Chosen apps": [filter] = appId → allowed userIds (null / not in the map = all users, old setting) */
    fun allowed(uid: Int, filter: Map<Int, Set<Int>?>): Boolean {
        val f = filter[appId(uid)] ?: return true
        return userId(uid) in f
    }

    /** Log: "com.tencent.mm → uid 10234,99910234" */
    fun line(pkg: String, uids: Collection<Int>): String = "$pkg → uid ${uids.joinToString(",")}"
}
