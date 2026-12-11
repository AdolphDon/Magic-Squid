package com.localmusic.importer;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SourceBrowsers {
    static final String SYSTEM = "本机默认浏览器";
    private static final int ALL_HANDLERS = PackageManager.MATCH_ALL | PackageManager.MATCH_DEFAULT_ONLY;

    static final class Entry {
        final String pkg, label;
        Entry(String pkg, String label) { this.pkg = pkg; this.label = label; }
    }

    // Resolve against a generic web address so a site's deep-link app cannot become its default browser.
    private static Intent genericWeb() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("https://browser.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE);
    }

    static String systemPackage(PackageManager pm) {
        ResolveInfo resolved = pm.resolveActivity(genericWeb(), PackageManager.MATCH_DEFAULT_ONLY);
        if (resolved == null || resolved.activityInfo == null) return null;
        String pkg = resolved.activityInfo.packageName;
        return pm.resolveActivity(genericWeb().setPackage(pkg), PackageManager.MATCH_DEFAULT_ONLY) == null ? null : pkg;
    }

    static List<Entry> available(PackageManager pm) {
        Set<String> browsers = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_WEB_SEARCH), ALL_HANDLERS))
            browsers.add(r.activityInfo.packageName);
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER), PackageManager.MATCH_ALL))
            browsers.add(r.activityInfo.packageName);
        browsers.add(systemPackage(pm));

        Set<String> seen = new HashSet<>();
        List<Entry> entries = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(genericWeb(), ALL_HANDLERS)) {
            String pkg = r.activityInfo.packageName;
            if (r.activityInfo.exported && seen.add(pkg))
                entries.add(new Entry(pkg, r.activityInfo.applicationInfo.loadLabel(pm).toString()));
        }
        // Put dedicated browsers first, while retaining lightweight browsers that only advertise web links.
        Collator order = Collator.getInstance();
        entries.sort((a, b) -> {
            int group = Boolean.compare(browsers.contains(b.pkg), browsers.contains(a.pkg));
            return group != 0 ? group : order.compare(a.label, b.label);
        });
        entries.add(0, new Entry("", SYSTEM));
        return entries;
    }

    private SourceBrowsers() {}
}
