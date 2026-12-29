package com.gameadshield

/** One downloadable HaGeZi list. [id] is the file name part on the HaGeZi repository and on the phone. */
enum class HageziList(val id: String, val label: String, val minEntries: Int) {
    LIGHT("light", "Light", 20_000),
    NORMAL("multi", "Normal", 20_000),
    PRO("pro", "Pro", 20_000),
    PRO_PLUS("pro.plus", "Pro++", 20_000),
    ULTIMATE("ultimate", "Ultimate", 20_000),
    POPUP("popupads", "Pop-up ads", 2_000),
    FAKE("fake", "Fake sites", 500),
    NSFW("nsfw", "Adult sites", 20_000);

    /** Where to download the plain-domain version, most reliable source first. */
    fun urls(): List<String> = listOf(
        "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/$id-onlydomains.txt",
        "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/wildcard/$id-onlydomains.txt",
    )
}

/** The five protection levels. Each one switches on one HaGeZi list; your own blocklist is always on as well. */
enum class Level(val id: String, val label: String, val list: HageziList, val blurb: String, val risk: String) {
    LIGHT("light", "Light", HageziList.LIGHT, "Basic cleanup of ads and trackers. About 100,000 domains.", "Very unlikely to break anything"),
    NORMAL("normal", "Normal", HageziList.NORMAL, "Balanced blocking of ads, trackers, scams and malware. About 195,000 domains.", "Low risk"),
    PRO("pro", "Pro", HageziList.PRO, "Stronger blocking, the usual recommendation. About 240,000 domains.", "Low to moderate risk"),
    PRO_PLUS("proplus", "Pro++", HageziList.PRO_PLUS, "Aggressive. About 275,000 domains.", "May block some real sites or app features"),
    ULTIMATE("ultimate", "Ultimate", HageziList.ULTIMATE, "Most aggressive. About 300,000 domains.", "Can break apps and sites, including some Meta and Microsoft features");

    companion object {
        val DEFAULT = PRO

        fun fromId(id: String?): Level = entries.firstOrNull { it.id == id } ?: DEFAULT

        /**
         * The lists to download and use for the settings: the level's list, plus the pop-up and fake-site
         * lists and the adult-site list when they are switched on.
         */
        fun listsFor(level: Level, popupAndFake: Boolean, nsfw: Boolean): List<HageziList> {
            val out = arrayListOf(level.list)
            if (popupAndFake) {
                out.add(HageziList.POPUP)
                out.add(HageziList.FAKE)
            }
            if (nsfw) out.add(HageziList.NSFW)
            return out
        }
    }
}
