package app.palm143;

/**
 * Pure parsing for Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
 * (colon-separated "package/Class" entries). No Android deps so it
 * can be unit-tested on a plain JVM.
 *
 * 1.2.9 fault case: Palm stays in this list (switch shows ON in
 * system settings) while the service process is dead ("此服务出现
 * 故障"). Healing must remove + re-add the entry to force a rebind;
 * merely seeing it listed is NOT proof the service is alive.
 */
final class A11yList {

    private A11yList() {}

    static String component(String pkg) {
        return pkg + "/" + pkg + ".PalmA11y";
    }

    /** True when an entry belongs to pkg (any class in it). */
    static boolean isListed(String list, String pkg) {
        if (list == null || pkg == null) return false;
        for (String e : list.split(":")) {
            String t = e.trim();
            if (t.equals(pkg) || t.startsWith(pkg + "/")) return true;
        }
        return false;
    }

    /** List with every entry of pkg removed; others untouched. */
    static String without(String list, String pkg) {
        if (list == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String e : list.split(":")) {
            String t = e.trim();
            if (t.isEmpty() || t.equals(pkg)
                    || t.startsWith(pkg + "/")) continue;
            if (sb.length() > 0) sb.append(':');
            sb.append(t);
        }
        return sb.toString();
    }

    /** List with pkg's PalmA11y entry present exactly once. */
    static String with(String list, String pkg) {
        String base = without(list, pkg);
        return base.isEmpty() ? component(pkg)
                : base + ":" + component(pkg);
    }

    /** Only characters a real enabled-services list can contain;
     *  anything else must never reach a shell command. */
    static boolean isSafe(String list) {
        return list == null || list.matches("[A-Za-z0-9._/:]*");
    }
}
