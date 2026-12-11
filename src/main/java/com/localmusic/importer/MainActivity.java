package com.localmusic.importer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.widget.AdapterView;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Activity {
    private static final int INK = 0xff202b36, MUTED = 0xff65717d, ACCENT = 0xff00796b;
    private static final int LINE = 0xffe5e9ec, PAPER = 0xfff6f8fa, TINT = 0xffe7f4ef;
    private static final int BLUE = 0xff336d9b, BLUE_TINT = 0xffedf4fa;
    private static final int AMBER_TINT = 0xfffff0d9, AMBER_INK = 0xff81530c;
    private static final int DISABLED = 0xff5e6b69;
    private static final int SCAN_FOLDER = 101, SAVE_FOLDER = 102, DOWNLOAD_FOLDER = 103, PICK_DOWNLOADED = 104;
    private static final int PICK_COVER = 105;
    private static final int DOWNLOAD_SOURCE_FOLDER = 106, DOWNLOAD_ACCESS = 107;
    private static final int ARCHIVE_FOLDER = 108;
    private static final int SETUP_PARENT = 109;
    private static final int EXPORT_RECOVERY = 110;
    private String recoveryName;
    private static final int PAGE_SIZE = 40;
    private static final int HOST_POLL_MS = 4000;
    private static final String[] DIR_KEYS = {"scan_dir", "save_dir", "download_dir", "download_source_dir", "archive_dir"};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<Uri> selected = new HashSet<>();
    private final Set<Uri> hostedSelection = new HashSet<>();
    private final Set<Uri> downloadSelection = new HashSet<>();
    private final List<Uri> pendingShares = new ArrayList<>();
    private List<AudioFolders.Item> files = new ArrayList<>();
    private List<AudioFolders.Item> downloadedFiles = new ArrayList<>();
    private SharedPreferences prefs;
    private Future<?> task;
    private volatile boolean cancelled;
    private boolean receivingDownloads;
    private Uri scanDir, saveDir, archiveDir, downloadSourceDir;
    private final Handler hostingHandler = new Handler(Looper.getMainLooper());
    private final Runnable hostingPoll = this::pollHosting;
    private final Map<Uri, String> seenDownloads = new HashMap<>(), attemptedDownloads = new HashMap<>();
    private final Set<Uri> stableDownloads = new HashSet<>();
    private final Map<Uri, String> attemptedQueue = new HashMap<>();
    private final Map<Uri, Integer> coverAttempts = new HashMap<>();
    private final Map<Uri, Long> nextCoverAttempt = new HashMap<>();
    private final Map<Uri, String> returnedReviews = new java.util.concurrent.ConcurrentHashMap<>();
    private boolean hostingTask, hostingPermissionPending, hostingBaseline;
    private HostingJournal journal;
    private ScrollView mainScroll;
    private LinearLayout actionFooter;
    private EditText shareInput;
    private String cleanLinks = "";
    private TextView linkPreview, downloadStatus, websiteHost;
    private Button copyLinks, openWebsite, importDownloads, customizeWebsite;
    private RadioGroup sourceChoices;
    private WebsiteSource selectedSource;
    private Button scanDownloads, moveDownloads, cancelDownload;
    private DirectoryButton downloadSourceFolder, downloadFolder, scanFolder, saveFolder, archiveFolder;
    private LinearLayout downloadRows;
    private int visibleDownloads = PAGE_SIZE;
    private int visibleCount = PAGE_SIZE;
    private Button refresh, selectAll, deletePending, enrich, cancel, editTags;
    private Button browseLibrary;
    private Button setupDirectories;
    private ImageButton settings;
    private TextView count, status;
    private LinearLayout fileRows, results, resultHeader;
    private Button refreshResults;
    private ProgressBar progress;
    private CheckBox lyrics, metadata, infer, lrcOnly, besideAudio, hosting, hostZip;
    private TagEditor tagEditor;
    private final Map<Uri, Review> reviews = new java.util.LinkedHashMap<>();
    private LinearLayout queueBar;
    private View queueDivider;
    private QueueButton reviewButton, laterButton;
    private AlertDialog reviewDialog;
    private ReviewCards activeCards;
    private List<Uri> repeatNoticeSongs;
    private LaterList laterList;
    private final Set<Uri> reviewOffers = new java.util.LinkedHashSet<>();
    private final Set<Uri> repeatedOffers = new HashSet<>();
    private boolean resumed;

    private static final class Review {
        final AudioFolders.Item item;
        final Uri output, archive;
        final String fingerprint;
        final LocalLibrary.Pending pending;
        final boolean metadata, lyrics;
        Review(AudioFolders.Item item, Uri output, Uri archive, String fingerprint, LocalLibrary.Pending pending,
               boolean metadata, boolean lyrics) {
            this.item = item; this.output = output; this.archive = archive; this.fingerprint = fingerprint;
            this.pending = pending; this.metadata = metadata; this.lyrics = lyrics;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getPreferences(MODE_PRIVATE);
        journal = new HostingJournal(this);
        selectedSource = loadSource();
        scanDir = savedDirectory(0);
        saveDir = savedDirectory(1);
        if (scanDir == null) scanDir = savedDirectory(2);
        downloadSourceDir = savedDirectory(3);
        archiveDir = savedDirectory(4);

        LinearLayout root = column();
        root.setBackgroundColor(Color.WHITE);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
        }

        LinearLayout header = row();
        header.setPadding(dp(20), dp(4), dp(12), dp(4));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_magic_squid);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView title = heading(getString(R.string.app_name), 18);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams name = new LinearLayout.LayoutParams(0, -2, 1);
        name.leftMargin = dp(10);
        header.addView(title, name);
        Button route = quietButton("流转图", this::showWorkflow);
        route.setTooltipText("查看文件流转图");
        header.addView(route, new LinearLayout.LayoutParams(-2, -2));
        settings = new ImageButton(this);
        settings.setImageResource(R.drawable.ic_settings);
        settings.setContentDescription("设置");
        settings.setTooltipText("设置");
        settings.setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
        settings.setOnClickListener(view -> settings());
        header.addView(settings, new LinearLayout.LayoutParams(dp(48), dp(48)));
        add(root, centered(header), 0);

        mainScroll = new ScrollView(this);
        mainScroll.setFillViewport(true);
        mainScroll.setClipToPadding(false);
        mainScroll.setBackgroundColor(PAPER);
        LinearLayout modules = column();
        modules.setFocusableInTouchMode(true);
        mainScroll.addView(modules);

        LinearLayout source = section(modules, Color.WHITE);
        buildSource(source);
        View moduleGap = new View(this);
        moduleGap.setBackgroundColor(PAPER);
        modules.addView(moduleGap, new LinearLayout.LayoutParams(-1, dp(12)));

        LinearLayout local = section(modules, Color.WHITE);
        sectionTitle(local, "音乐补全", R.drawable.ic_enrich, AMBER_INK);
        LinearLayout folderHeader = row();
        folderHeader.addView(heading("文件目录", 14), new LinearLayout.LayoutParams(0, -2, 1));
        setupDirectories = quietButton("一键配置音乐目录", this::offerDirectorySetup);
        folderHeader.addView(setupDirectories);
        add(local, folderHeader, 12);
        scanFolder = directoryRow(local, "原始音乐临时目录【待补全】", () -> chooseFolder(SCAN_FOLDER));
        archiveFolder = directoryRow(local, "原始音乐存放目录", () -> chooseFolder(ARCHIVE_FOLDER));
        saveFolder = directoryRow(local, "完美音乐存放目录", () -> chooseFolder(SAVE_FOLDER));
        browseLibrary = quietButton("查看库内音乐", () -> new LibraryBrowser(saveDir).show());
        browseLibrary.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_note, 0, 0, 0);
        browseLibrary.setCompoundDrawablePadding(dp(6));
        local.addView(browseLibrary, new LinearLayout.LayoutParams(-2, -2));

        groupTitle(local, "补全选项", 20);
        lyrics = option("补全歌词", "lyrics", true);
        metadata = option("补全歌曲资料", "metadata", true);
        infer = option("从文件名补标签", "infer", true);
        add(local, paired(lyrics, metadata), 4);
        lrcOnly = option("仅保存 LRC", "lrc_only", false);
        besideAudio = option("LRC 存到原音频旁", "lrc_beside", true);
        lrcOnly.setOnCheckedChangeListener((view, checked) -> {
            prefs.edit().putBoolean("lrc_only", checked).apply();
            updateActions();
        });
        besideAudio.setOnCheckedChangeListener((view, checked) -> {
            prefs.edit().putBoolean("lrc_beside", checked).apply();
            updateActions();
        });
        add(local, paired(infer, lrcOnly), 0);
        add(local, besideAudio, 0);

        divider(local, 16);
        LinearLayout pendingHeader = row();
        TextView pendingTitle = heading("待处理音乐", 13);
        pendingTitle.setTextColor(MUTED);
        pendingTitle.setAccessibilityHeading(true);
        pendingHeader.addView(pendingTitle);
        count = text("", 12, MUTED);
        count.setGravity(Gravity.END);
        pendingHeader.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        add(local, pendingHeader, 20);
        LinearLayout tools = row();
        tools.setBackground(shape(PAPER, Color.TRANSPARENT));
        refresh = quietButton("扫描", this::scan);
        tools.addView(refresh, new LinearLayout.LayoutParams(0, -2, 1));
        selectAll = quietButton("全选", this::toggleAll);
        tools.addView(selectAll, new LinearLayout.LayoutParams(0, -2, 1));
        deletePending = quietButton("删除", this::confirmDeletePending);
        deletePending.setTooltipText("从临时目录删除勾选的音频");
        deletePending.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{DISABLED, 0xffa43c32}));
        tools.addView(deletePending, new LinearLayout.LayoutParams(0, -2, 1));
        add(local, tools, 0);
        fileRows = column();
        add(local, fileRows, 5);
        queueBar = row();
        queueBar.setBaselineAligned(false);
        queueBar.setBackground(shape(PAPER, LINE));
        queueBar.setClipToOutline(true);
        queueBar.setPadding(dp(1), dp(1), dp(1), dp(1));
        reviewButton = new QueueButton("缺项待确认", AMBER_INK, this::listReviews);
        laterButton = new QueueButton("已入库待编辑", BLUE, this::listLater);
        queueBar.addView(reviewButton, new LinearLayout.LayoutParams(0, -1, 1));
        queueDivider = new View(this);
        queueDivider.setBackgroundColor(LINE);
        queueDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams separator = new LinearLayout.LayoutParams(dp(1), -1);
        separator.setMargins(0, dp(10), 0, dp(10));
        queueBar.addView(queueDivider, separator);
        queueBar.addView(laterButton, new LinearLayout.LayoutParams(0, -1, 1));
        add(local, queueBar, 8);

        actionFooter = column();
        actionFooter.setBackgroundColor(Color.WHITE);
        divider(actionFooter, 0);
        LinearLayout footerActions = row();
        footerActions.setPadding(dp(20), dp(8), dp(20), dp(8));
        editTags = quietButton("编辑标签", () -> openTagEditor(selectedItems()));
        LinearLayout.LayoutParams editAction = new LinearLayout.LayoutParams(-2, -2);
        editAction.rightMargin = dp(8);
        footerActions.addView(editTags, editAction);
        enrich = button("补全选中", true, this::runEnrich);
        LinearLayout.LayoutParams primaryAction = new LinearLayout.LayoutParams(0, -2, 1);
        footerActions.addView(enrich, primaryAction);
        add(actionFooter, centered(footerActions), 0);
        actionFooter.setVisibility(View.GONE);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        progress.setVisibility(View.GONE);
        add(local, progress, 10);
        cancel = button("取消任务", false, this::cancelWork);
        cancel.setVisibility(View.GONE);
        add(local, cancel, 6);
        status = statusText();
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        add(local, status, 8);
        resultHeader = row();
        TextView recordTitle = heading("临时输出记录", 14);
        recordTitle.setAccessibilityHeading(true);
        resultHeader.addView(recordTitle, new LinearLayout.LayoutParams(0, -2, 1));
        refreshResults = quietButton("刷新", () -> {
            clearOutputRecords();
            toast("临时输出记录已清空");
        });
        refreshResults.setContentDescription("刷新，清空临时输出记录");
        resultHeader.addView(refreshResults);
        resultHeader.setVisibility(View.GONE);
        add(local, resultHeader, 8);
        results = column();
        add(local, results, 0);

        addSectionNavigation(root, (View) local.getParent());
        divider(root, 0);
        root.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        add(root, actionFooter, 0);
        setContentView(root);
        modules.requestFocus();
        updateDirectories();
        renderFiles();
        restoreReviews();
        if (state != null) {
            recoveryName = state.getString("recovery_name");
            shareInput.setText(state.getString("incoming_link_text", ""));
            ArrayList<Uri> savedShares = state.getParcelableArrayList("pending_shares");
            if (savedShares != null) pendingShares.addAll(savedShares);
        } else {
            receive(getIntent());
        }
        if (scanDir != null && pendingShares.isEmpty()) scan();
    }

    private void addSectionNavigation(LinearLayout root, View localSection) {
        Button websiteTab = quietButton("音源下载", () -> mainScroll.smoothScrollTo(0, 0));
        Button localTab = quietButton("音乐补全", () -> mainScroll.smoothScrollTo(0, localSection.getTop()));
        LinearLayout navigation = row();
        navigation.setPadding(dp(20), 0, dp(20), dp(6));
        websiteTab.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_note,0,0,0);
        localTab.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_enrich,0,0,0);
        for (Button tab : new Button[]{websiteTab, localTab}) {
            tab.setTextSize(14);
            tab.setMinWidth(0);
            tab.setCompoundDrawablePadding(dp(4));
            tab.setPadding(dp(12), dp(6), dp(12), dp(6));
            navigation.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        add(root, centered(navigation), 0);
        selectTab(websiteTab, true);
        selectTab(localTab, false);
        mainScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            boolean inLocal = y > 0 && (y + mainScroll.getHeight() / 4 >= localSection.getTop()
                    || !mainScroll.canScrollVertically(1));
            if (localTab.isSelected() == inLocal) return;
            selectTab(websiteTab, !inLocal);
            selectTab(localTab, inLocal);
            actionFooter.setVisibility(inLocal ? View.VISIBLE : View.GONE);
        });
    }

    private void showWorkflow() {
        LinearLayout form = dialogForm();
        flowNode(form, "下载目录", downloadSourceDir == null ? "下载（本机）" : path(downloadSourceDir), BLUE);
        flowLink(form, "↓   托管自动移入，或手动移入");
        flowNode(form, "原始音乐临时目录【待补全】", path(scanDir), AMBER_INK);
        flowLink(form, "↓   补全标签、歌词和封面");
        flowNode(form, "补全副本 → 完美音乐存放目录", path(saveDir), ACCENT);
        flowNode(form, "原文件 → 原始音乐存放目录", path(archiveDir), BLUE);
        divider(form, 12);
        add(form, text("手动选择「仅保存 LRC」时，音频留在原处，歌词保存到原音频旁或完美音乐存放目录。", 13, MUTED), 12);
        divider(form, 16);
        add(form, text("创作者-GZY-20050602", 13, MUTED), 12);
        add(form, text("欢迎各位投稿给出您宝贵的意见：", 13, MUTED), 6);
        TextView email = text("2277287371@qq.com", 14, 0xff806331);
        email.setTextIsSelectable(true);
        add(form, email, 2);
        new AlertDialog.Builder(this).setTitle("文件流转图").setView(dialogScroll(form))
                .setPositiveButton("关闭", null).show();
    }

    private String path(Uri tree) {
        String value = AudioFolders.label(tree);
        return value.isEmpty() ? "内部存储" : value;
    }

    private void flowNode(LinearLayout form, String label, String path, int color) {
        LinearLayout line = row();
        ImageView folder = new ImageView(this);
        folder.setImageResource(R.drawable.ic_folder);
        folder.setImageTintList(ColorStateList.valueOf(color));
        folder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(folder,new LinearLayout.LayoutParams(dp(22),dp(22)));
        LinearLayout info = column();
        info.setPadding(dp(12),0,0,0);
        TextView name = heading(label, 15);
        add(info, name, 0);
        add(info, text(path, 13, MUTED), 2);
        line.addView(info,new LinearLayout.LayoutParams(0,-2,1));
        add(form,line,12);
    }

    private void flowLink(LinearLayout form, String label) {
        TextView step = text(label, 13, MUTED);
        step.setPadding(dp(8), dp(2), 0, 0);
        add(form, step, 7);
    }

    private void selectTab(Button tab, boolean selected) {
        tab.setSelected(selected);
        tab.setTextColor(selected ? ACCENT : MUTED);
        tab.setCompoundDrawableTintList(ColorStateList.valueOf(selected ? ACCENT : MUTED));
        tab.setTypeface(Typeface.create(selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        tab.setBackground(ripple(selected ? TINT : Color.TRANSPARENT, Color.TRANSPARENT));
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("incoming_link_text", shareInput.getText().toString());
        state.putParcelableArrayList("pending_shares", new ArrayList<>(pendingShares));
        state.putString("recovery_name", recoveryName);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receive(intent);
    }

    private enum WebsiteSource {
        FIRST("默认1", ShareLinks.DEFAULT_WEBSITE),
        SECOND("默认2", URI.create("https://tidal-dl.pages.dev/")),
        CUSTOM("自定义3", null);

        final String label;
        final URI website;
        WebsiteSource(String label, URI website) { this.label = label; this.website = website; }
        String defaultAddress() { return website == null ? "" : website.toString(); }
        String defaultHead() { return this == CUSTOM ? "" : ShareLinks.DEFAULT_HEAD; }
        String displayName(String name) { return name.trim().isEmpty() ? label : name.trim(); }
    }

    private WebsiteSource loadSource() {
        String mode = prefs.getString("website_source", "");
        for (WebsiteSource source : WebsiteSource.values()) if (source.name().equals(mode)) return source;
        String legacy = prefs.getString("download_website", "");
        WebsiteSource initial = legacy.isEmpty() || ShareLinks.DEFAULT_WEBSITE.toString().equals(legacy)
                ? WebsiteSource.FIRST : WebsiteSource.CUSTOM;
        SharedPreferences.Editor changes = prefs.edit().putString("website_source", initial.name());
        if (initial == WebsiteSource.CUSTOM) changes.putString("address_CUSTOM", legacy);
        String oldHead = prefs.getString("link_head", "");
        if (!oldHead.isEmpty()) changes.putString("head_" + initial.name(), oldHead);
        changes.remove("download_website").remove("link_head").remove("link_tail").apply();
        return initial;
    }

    private URI downloadWebsite() {
        String address = sourceAddress(selectedSource);
        try { return address.isEmpty() ? null : ShareLinks.website(address); }
        catch (IllegalArgumentException invalidSavedAddress) { return null; }
    }

    private String sourceAddress(WebsiteSource source) {
        return prefs.getString("address_" + source.name(), source.defaultAddress());
    }

    private String sourceHead(WebsiteSource source) {
        return prefs.getString("head_" + source.name(), source.defaultHead());
    }

    private String sourceName(WebsiteSource source) {
        return source.displayName(prefs.getString("name_" + source.name(), source.label));
    }

    private String sourceBrowser(WebsiteSource source) {
        return prefs.getString("browser_" + source.name(), "");
    }

    private void openDownloadWebsite() {
        URI website = downloadWebsite();
        if (website == null) {
            sourceSettings(true);
            return;
        }
        if (!cleanLinks.isEmpty()) copyCleanLinks();
        Bundle browserOptions = new Bundle();
        // The null session requests a Custom Tab without pre-binding a browser service.
        browserOptions.putBinder("android.support.customtabs.extra.SESSION", null);
        int height = getWindow().getDecorView().getHeight();
        if (height > 0 && getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            browserOptions.putInt("androidx.browser.customtabs.extra.INITIAL_ACTIVITY_HEIGHT_PX", height * 4 / 5);
        }
        Intent browserTab = new Intent(Intent.ACTION_VIEW, Uri.parse(website.toASCIIString()).normalizeScheme())
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .putExtras(browserOptions);
        String pkg = sourceBrowser(selectedSource);
        if (pkg.isEmpty()) {
            openInSystemBrowser(browserTab);
            return;
        }
        try {
            startActivity(new Intent(browserTab).setPackage(pkg));
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            new AlertDialog.Builder(this).setTitle("所选浏览器不可用")
                    .setMessage("是否使用本机默认浏览器打开这一次？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("打开", (dialog, which) -> openInSystemBrowser(browserTab)).show();
        }
    }

    private void openInSystemBrowser(Intent browserTab) {
        try {
            startActivity(new Intent(browserTab).setPackage(SourceBrowsers.systemPackage(getPackageManager())));
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            toast("未找到可打开此网页的浏览器");
        }
    }

    private void settings() {
        new AlertDialog.Builder(this).setTitle("设置")
                .setItems(new String[]{"音源设置", "下载接收设置", "恢复备份", "撤销最近一次标签覆盖"}, (dialog, which) -> {
                    if (which == 0) sourceSettings();
                    else if (which == 1) downloadSettings();
                    else if (which == 2) openRecoveryCopies();
                    else undoOverwrite();
                }).show();
    }

    private void undoOverwrite() {
        String name = TagUndo.name(this);
        if (name.isEmpty()) { toast("暂无可撤销的标签覆盖"); return; }
        new AlertDialog.Builder(this).setTitle("撤销标签覆盖").setMessage("将「" + name + "」恢复到上次覆盖前，包括此次修改的同名 LRC。")
                .setNegativeButton("返回",null).setPositiveButton("撤销覆盖",(d,w) -> work("正在恢复原文件", () -> {
                    TagUndo.restore(this);
                    return () -> { refreshLaterRecords(); showStatus("已撤销覆盖 · " + name); toast("已撤销覆盖"); };
                })).show();
    }

    private void openRecoveryCopies() {
        List<java.io.File> backups = RecoveryCopies.list(this);
        if (backups.isEmpty()) { toast("暂无待恢复的备份"); return; }
        String[] labels = new String[backups.size()];
        for (int i = 0; i < labels.length; i++) {
            java.io.File file = backups.get(i);
            labels[i] = RecoveryCopies.displayName(file) + "\n"
                    + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(file.lastModified()));
        }
        new AlertDialog.Builder(this).setTitle("选择要导出的原件").setItems(labels, (d, i) -> {
            recoveryName = backups.get(i).getName();
            launchPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), EXPORT_RECOVERY);
        }).setNegativeButton("返回", null).show();
    }

    private void pickDownloads() {
        if (task != null) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[]{"audio/*", "application/flac", "application/x-flac", "application/octet-stream"})
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", "primary:Download"));
        launchPicker(picker, PICK_DOWNLOADED);
    }

    private RadioGroup sourcePicker(WebsiteSource initial) {
        RadioGroup choices = new RadioGroup(this);
        choices.setOrientation(LinearLayout.HORIZONTAL);
        choices.setBaselineAligned(false);
        for (WebsiteSource choice : WebsiteSource.values()) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setTag(choice);
            setSourceLabel(option, sourceName(choice));
            option.setSingleLine(true);
            option.setEllipsize(TextUtils.TruncateAt.END);
            option.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{BLUE, MUTED}));
            option.setTextSize(13);
            option.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            option.setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
            option.setButtonDrawable(null);
            option.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.source_dot, 0, 0, 0);
            option.setCompoundDrawablePadding(dp(6));
            option.setPaddingRelative(dp(2), 0, dp(8), 0);
            option.setMinHeight(dp(48));
            option.setMinWidth(dp(48));
            RadioGroup.LayoutParams size = new RadioGroup.LayoutParams(0, -2, 1);
            if (choice != WebsiteSource.FIRST) size.setMarginStart(dp(6));
            choices.addView(option, size);
            if (choice == initial) choices.check(option.getId());
        }
        return choices;
    }

    private void setSourceLabel(RadioButton option, String name) {
        option.setText(name);
        option.setTooltipText(name);
    }

    private void buildSource(LinearLayout source) {
        LinearLayout header = sectionTitle(source, "音源下载", R.drawable.ic_note, BLUE);
        customizeWebsite = quietButton("音源设置", this::sourceSettings);
        customizeWebsite.setTextColor(BLUE);
        header.addView(customizeWebsite, new LinearLayout.LayoutParams(-2, -2));
        sourceChoices = sourcePicker(selectedSource);
        add(source, sourceChoices, 0);
        sourceChoices.setOnCheckedChangeListener((group, id) -> {
            RadioButton checked = group.findViewById(id);
            if (checked == null || selectedSource == checked.getTag()) return;
            selectedSource = (WebsiteSource) checked.getTag();
            prefs.edit().putString("website_source", selectedSource.name()).apply();
            refreshSource();
        });
        websiteHost = text(websiteLabel(), 13, MUTED);
        websiteHost.setMaxLines(1);
        websiteHost.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(source, websiteHost, 0);
        shareInput = field(source, "歌曲链接", "", 2, 32000);
        shareInput.setHint("粘贴链接或完整分享文本");
        linkPreview = text("", 12, ACCENT);
        linkPreview.setMaxLines(3);
        linkPreview.setEllipsize(TextUtils.TruncateAt.END);
        linkPreview.setPadding(dp(10), dp(8), dp(10), dp(8));
        linkPreview.setBackground(shape(TINT, Color.TRANSPARENT));
        linkPreview.setVisibility(View.GONE);
        add(source, linkPreview, 6);
        Button paste = quietButton("粘贴链接", () -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0 || clip.getItemAt(0).getText() == null) {
                toast("剪贴板没有链接文本");
            } else {
                shareInput.setText(clip.getItemAt(0).getText());
            }
        });
        copyLinks = quietButton("复制整理后链接", this::copyCleanLinks);
        add(source, paired(paste, copyLinks), 2);
        openWebsite = button("打开音源网站", true, this::openDownloadWebsite);
        add(source, openWebsite, 4);
        divider(source, 16);
        groupTitle(source, "下载入库", 12);
        downloadSourceFolder = directoryRow(source, "下载目录", this::chooseDownloadSource);
        downloadFolder = directoryRow(source, "原始音乐临时目录", () -> chooseFolder(DOWNLOAD_FOLDER));
        hosting = new CheckBox(this);
        hosting.setText("临时托管");
        hosting.setTextSize(14);
        hosting.setTextColor(INK);
        hosting.setMinHeight(dp(48));
        hosting.setButtonTintList(controlColors());
        hosting.setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
        hosting.setPadding(dp(10), dp(2), dp(10), dp(2));
        hosting.setOnClickListener(view -> {
            if (hosting.isChecked()) startHosting();
            else stopHosting("临时托管已关闭");
        });
        LinearLayout hostingRow = row();
        hostingRow.setBackground(shape(BLUE_TINT,Color.TRANSPARENT));
        hostingRow.addView(hosting,new LinearLayout.LayoutParams(0,-2,1));
        Button jobs = quietButton("托管任务",this::showHostingJobs);
        jobs.setTextColor(BLUE);
        jobs.setCompoundDrawablesRelativeWithIntrinsicBounds(0,0,R.drawable.ic_chevron,0);
        hostingRow.addView(jobs);
        add(source,hostingRow,10);
        hostZip = option("托管时自动解压专辑 ZIP", "host_album_zip", false);
        add(source, hostZip, 0);
        scanDownloads = button("扫描下载目录", false, this::scanDownloadSource);
        importDownloads = quietButton("选择音频", this::pickDownloads);
        importDownloads.setContentDescription("从文件选择器复制音频");
        add(source, paired(scanDownloads, importDownloads), 12);
        downloadRows = column();
        add(source, downloadRows, 3);
        moveDownloads = button("移入临时目录", true, this::confirmMoveDownloads);
        add(source, moveDownloads, 8);
        downloadStatus = statusText();
        downloadStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        downloadStatus.setVisibility(View.GONE);
        add(source, downloadStatus, 6);
        cancelDownload = button("取消下载入库任务", false, this::cancelWork);
        add(source, cancelDownload, 6);

        shareInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                showCleanLinks(value.toString());
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        copyLinks.setEnabled(false);
    }

    private void chooseDownloadSource() {
        new AlertDialog.Builder(this).setTitle("下载目录")
                .setItems(new String[]{"使用本机下载目录", "选择其他文件夹"}, (dialog, which) -> {
                    if (which == 1) {
                        chooseFolder(DOWNLOAD_SOURCE_FOLDER);
                        return;
                    }
                    selectDirectory(3, null);
                }).show();
    }

    private void resetDownloadFiles() {
        downloadedFiles.clear();
        downloadSelection.clear();
        visibleDownloads = PAGE_SIZE;
        showDownloadStatus("");
        updateDirectories();
        renderDownloadedFiles();
    }

    private void startHosting() {
        if (task != null || !archiveConfigurationReady()
                || AudioFolders.sameDownloadFolderUnchecked(downloadSourceDir, scanDir)
                || AudioFolders.sameDownloadFolderUnchecked(downloadSourceDir, saveDir)
                || AudioFolders.sameDownloadFolderUnchecked(downloadSourceDir, archiveDir)) {
            hosting.setChecked(false);
            showDownloadStatus("请先设置三个不同于下载目录的可写文件夹，再开启临时托管");
            return;
        }
        if (downloadSourceDir == null && Build.VERSION.SDK_INT < 30) {
            hosting.setChecked(false);
            chooseFolder(DOWNLOAD_SOURCE_FOLDER);
            return;
        }
        if (downloadSourceDir == null && !Environment.isExternalStorageManager()) {
            hosting.setChecked(false);
            hostingPermissionPending = true;
            requestDownloadAccess();
            return;
        }
        try {
            startForegroundService(new Intent(this, HostingService.class));
        } catch (IllegalStateException | SecurityException unavailable) {
            hosting.setChecked(false);
            showDownloadStatus("无法启动临时托管，请在应用首页重试");
            return;
        }
        seenDownloads.clear();
        stableDownloads.clear();
        attemptedDownloads.clear();
        attemptedQueue.clear();
        coverAttempts.clear();
        nextCoverAttempt.clear();
        hostingBaseline = false;
        showDownloadStatus("正在启动临时托管");
        updateActions();
        hostingHandler.postDelayed(hostingPoll, 500);
    }

    private void stopHosting(String message) {
        hosting.setChecked(false);
        hostingHandler.removeCallbacks(hostingPoll);
        if (hostingTask && task != null) cancelWork();
        stopService(new Intent(this, HostingService.class));
        showDownloadStatus(message);
        updateActions();
    }

    private void pollHosting() {
        if (!hosting.isChecked() || isDestroyed()) return;
        if (!HostingService.active) {
            stopHosting("临时托管已停止");
            return;
        }
        hostingHandler.postDelayed(hostingPoll, HOST_POLL_MS);
        if (task != null || !pendingShares.isEmpty() || tagEditor != null || reviewDialog != null) return;
        Uri source = downloadSourceDir, pending = scanDir, perfect = saveDir, archive = archiveDir;
        boolean includeZip = hostZip.isChecked();
        boolean fetch = lyrics.isChecked(), fetchMetadata = metadata.isChecked(), inferNames = infer.isChecked();
        hostingTask = true;
        receivingDownloads = true;
        work(null, () -> {
            android.content.ContentResolver resolver = getContentResolver();
            List<AudioFolders.Item> downloads = AudioFolders.scanDownloads(resolver, source, includeZip, pending, perfect, archive);
            boolean initial = !hostingBaseline;
            int moved = 0, retained = 0, failed = 0, albums = 0, skippedZips = 0;
            Set<Uri> remaining = new HashSet<>();
            for (AudioFolders.Item item : downloads) {
                checkCancelled();
                remaining.add(item.uri);
                try {
                    String version = AudioFolders.fingerprint(resolver, item);
                    if (version.startsWith("?:")) continue;
                    boolean album = item.extension.equals("zip");
                    String previous = seenDownloads.put(item.uri, version);
                    if (album && !version.equals(previous) && AlbumZip.imported(this, item, pending, version)) {
                        attemptedDownloads.put(item.uri, version);
                        dismissDownloadRow(item.uri);
                        continue;
                    }
                    if (initial && !album) attemptedDownloads.put(item.uri, version);
                    else if (!version.equals(previous)) stableDownloads.remove(item.uri);
                    else if (!version.equals(attemptedDownloads.get(item.uri)) && !stableDownloads.add(item.uri)) {
                        attemptedDownloads.put(item.uri, version);
                        if (album && !AlbumZip.hasSupportedAudio(this, item, version)) {
                            skippedZips++;
                            dismissDownloadRow(item.uri);
                            journal.record(item, jobScope(), true, version, "完成", "没有 FLAC、MP3 或 M4A，已跳过此 ZIP");
                            continue;
                        }
                        journal.record(item, jobScope(), true, version, "正在移入", "");
                        if (album) {
                            if (AlbumZip.unpack(this, item, pending, version) != null) albums++;
                            dismissDownloadRow(item.uri);
                            journal.record(item, jobScope(), true, version, "完成", "专辑已解压到临时目录");
                            continue;
                        }
                        AudioFolders.DownloadMove transfer = AudioFolders.moveDownload(resolver, item, pending);
                        if (transfer.removed) {
                            moved++;
                            dismissDownloadRow(item.uri);
                        } else retained++;
                        journal.record(item, jobScope(), true, version, "完成", transfer.removed ? "已移入临时目录" : "已复制到临时目录，下载原件仍保留");
                    }
                } catch (Exception error) {
                    checkCancelled();
                    failed++;
                    journal.record(item, jobScope(), true, seenDownloads.get(item.uri), "移入失败", reason(error));
                    reportError(item.name, error);
                }
            }
            hostingBaseline = true;
            seenDownloads.keySet().retainAll(remaining);
            attemptedDownloads.keySet().retainAll(remaining);
            stableDownloads.retainAll(remaining);
            BatchResults batch = new BatchResults();
            List<AudioFolders.Item> queue = AudioFolders.scanPending(resolver, pending, perfect, archive, source);
            Map<Uri, String> ready = new HashMap<>();
            for (AudioFolders.Item item : queue) {
                checkCancelled();
                try {
                    String version = AudioFolders.fingerprint(resolver, item);
                    if (version.equals(returnedReviews.get(item.uri))) continue;
                    version += ":" + fetch + ":" + fetchMetadata + ":" + inferNames;
                    if (version.equals(attemptedQueue.get(item.uri))) {
                        Long due = nextCoverAttempt.get(item.uri);
                        if (due == null || android.os.SystemClock.elapsedRealtime() < due) continue;
                    } else coverAttempts.remove(item.uri);
                    ready.put(item.uri, version);
                } catch (Exception error) {
                    checkCancelled();
                    batch.failed++;
                    journal.record(item, jobScope(), false, "", "补全失败", reason(error));
                    reportError(item.name, error);
                }
            }
            if (!ready.isEmpty()) runOnUiThread(() -> {
                if (isDestroyed() || cancelled || !hosting.isChecked()) return;
                hostedSelection.addAll(ready.keySet());
                setPendingFiles(queue);
            });
            for (AudioFolders.Item item : queue) {
                checkCancelled();
                String version = ready.get(item.uri);
                if (version == null) continue;
                try {
                    nextCoverAttempt.remove(item.uri);
                    attemptedQueue.put(item.uri, version);
                    journal.record(item, jobScope(), false, "", "正在补全", "");
                    processAudio(item, perfect, archive, fetch, fetchMetadata, inferNames, false, false, true, batch);
                    if (batch.archived > 0 && !AudioFolders.exists(resolver, item.uri)) {
                        attemptedQueue.remove(item.uri);
                    }
                } catch (LocalLibrary.Pending pendingCover) {
                    checkCancelled();
                    batch.pending++;
                    journal.record(item, jobScope(), false, "", pendingCover.draft == null ? "需要检查" : "缺项待确认", pendingCover.getMessage());
                    int attempts = coverAttempts.getOrDefault(item.uri, 0) + 1;
                    coverAttempts.put(item.uri, attempts);
                    if (pendingCover.retry && attempts <= 2) {
                        int minutes = attempts == 1 ? 1 : 5;
                        nextCoverAttempt.put(item.uri, android.os.SystemClock.elapsedRealtime() + minutes * 60_000L);
                    }
                    if (pendingCover.draft == null) reportError(item.name, pendingCover);
                } catch (Exception error) {
                    checkCancelled();
                    batch.failed++;
                    journal.record(item, jobScope(), false, "", "补全失败", reason(error));
                    reportError(item.name, error);
                } finally {
                    runOnUiThread(() -> releaseHostedRow(item.uri));
                }
            }
            Set<Uri> queued = queueUris(queue);
            attemptedQueue.keySet().retainAll(queued);
            coverAttempts.keySet().retainAll(queued);
            nextCoverAttempt.keySet().retainAll(queued);
            List<AudioFolders.Item> pendingFiles = batch.archived == 0 ? queue
                    : AudioFolders.scanPending(resolver, pending, perfect, archive, source);
            String summary = "临时托管中 · 已移入 " + moved + " 首"
                    + (albums == 0 ? "" : " · 已解压 " + albums + " 张专辑")
                    + (skippedZips == 0 ? "" : " · 已跳过非音乐 ZIP " + skippedZips + " 个")
                    + (retained == 0 ? "" : " · 已复制但未删除来源 " + retained + " 首")
                    + (failed == 0 ? "" : " · 移入失败 " + failed + " 首")
                    + " · " + batch.summary(false);
            boolean changed = moved + albums + skippedZips + retained + failed + batch.saved + batch.failed + batch.pending > 0;
            return () -> {
                setPendingFiles(pendingFiles);
                if (changed) {
                    showDownloadStatus(summary);
                    showStatus(batch.summary(false));
                } else if (initial) showDownloadStatus(includeZip ? "临时托管中 · 将在文件稳定后解压未导入的专辑 ZIP" : "临时托管中 · 等待新下载");
            };
        });
    }

    private Set<Uri> queueUris(List<AudioFolders.Item> items) {
        Set<Uri> uris = new HashSet<>();
        for (AudioFolders.Item item : items) uris.add(item.uri);
        return uris;
    }

    private String jobScope() { return downloadSourceDir + "\n" + scanDir + "\n" + saveDir + "\n" + archiveDir; }

    private void showHostingJobs() {
        List<org.json.JSONObject> rows = journal.rows();
        if (rows.isEmpty()) { toast("暂无托管任务"); return; }
        rows.sort((a,b) -> Boolean.compare("完成".equals(a.optString("state")),"完成".equals(b.optString("state"))));
        Set<String> checked = new HashSet<>();
        LinearLayout body = dialogForm();
        TextView summary = text("", 13, MUTED);
        Button selectAll = quietButton("全选", () -> {});
        LinearLayout controls = paired(summary, selectAll);
        add(body, controls, 5);
        android.widget.ListView list = new android.widget.ListView(this);
        final AlertDialog[] dialogRef = new AlertDialog[1];
        @SuppressWarnings("unchecked")
        final ArrayAdapter<org.json.JSONObject>[] adapterRef = new ArrayAdapter[1];
        ArrayAdapter<org.json.JSONObject> adapter = new ArrayAdapter<org.json.JSONObject>(this,android.R.layout.simple_list_item_1,rows) {
            @Override public View getView(int position,View recycled,android.view.ViewGroup parent) {
                org.json.JSONObject row = getItem(position);
                String key = row.optString("uri");
                LinearLayout item = MusicPanel.column(MainActivity.this,8,8);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER_VERTICAL);
                CheckBox check = new CheckBox(MainActivity.this);
                check.setContentDescription("选择记录 " + row.optString("name"));
                check.setChecked(checked.contains(key));
                check.setOnCheckedChangeListener((button, selected) -> {
                    if (selected) checked.add(key); else checked.remove(key);
                    refreshSelectionControls(rows, checked, summary, selectAll, list, dialogRef[0]);
                });
                item.addView(check, new LinearLayout.LayoutParams(dp(48), dp(48)));
                LinearLayout content = column();
                TextView name = heading(row.optString("name"),15);
                name.setSingleLine(false);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                content.addView(name);
                LinearLayout meta = row();
                TextView state = text(row.optString("state"),13,"完成".equals(row.optString("state")) ? ACCENT : AMBER_INK);
                meta.addView(state,new LinearLayout.LayoutParams(0,-2,1));
                meta.addView(text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                        .format(new java.util.Date(row.optLong("time"))),12,MUTED));
                MainActivity.this.add(content,meta,4);
                item.addView(content,new LinearLayout.LayoutParams(0,-2,1));
                item.setBackground(ripple(Color.TRANSPARENT, LINE));
                item.setOnClickListener(v -> showHostingJobDetails(row, rows, checked, adapterRef[0], summary, selectAll,
                        list, dialogRef[0]));
                return item;
            }
        };
        adapterRef[0] = adapter;
        list.setAdapter(adapter);
        list.setDivider(new android.graphics.drawable.ColorDrawable(LINE));
        list.setDividerHeight(dp(1));
        int listHeight = Math.min(dp(440), getResources().getDisplayMetrics().heightPixels * 3 / 5);
        body.addView(list, new LinearLayout.LayoutParams(-1, listHeight));
        AlertDialog dialog = new AlertDialog.Builder(this).setCustomTitle(MusicPanel.header(this, "托管任务",
                        "选择多条记录后可批量移除；不会删除对应的音乐文件"))
                .setView(body).setNeutralButton("删除所选", null).setNegativeButton("关闭", null).create();
        dialogRef[0] = dialog;
        selectAll.setOnClickListener(v -> {
            boolean select = checked.size() != rows.size();
            checked.clear();
            if (select) for (org.json.JSONObject row : rows) checked.add(row.optString("uri"));
            adapter.notifyDataSetChanged();
            refreshSelectionControls(rows, checked, summary, selectAll, list, dialog);
        });
        dialog.setOnShowListener(ignored -> {
            Button delete = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            delete.setEnabled(false);
            delete.setOnClickListener(v -> confirmDeleteHostingRows(dialog, rows, checked, adapter,
                    summary, selectAll, list));
            MusicPanel.style(dialog);
            refreshSelectionControls(rows, checked, summary, selectAll, list, dialog);
        });
        dialog.show();
        MusicPanel.style(dialog);
    }

    private void refreshSelectionControls(List<org.json.JSONObject> rows, Set<String> checked, TextView summary,
                                         Button selectAll, android.widget.ListView list, AlertDialog dialog) {
        int pending = 0;
        for (org.json.JSONObject row : rows) if (!"完成".equals(row.optString("state"))) pending++;
        summary.setText(pending + " 项待处理 · " + (rows.size() - pending) + " 项已完成 · 已选 " + checked.size());
        selectAll.setText(checked.size() == rows.size() && !rows.isEmpty() ? "取消全选" : "全选");
        if (list.getAdapter() instanceof ArrayAdapter) ((ArrayAdapter<?>) list.getAdapter()).notifyDataSetChanged();
        if (dialog != null && dialog.isShowing()) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!checked.isEmpty());
    }

    private void confirmDeleteHostingRows(AlertDialog dialog, List<org.json.JSONObject> rows, Set<String> checked,
                                          ArrayAdapter<org.json.JSONObject> adapter, TextView summary,
                                          Button selectAll, android.widget.ListView list) {
        if (checked.isEmpty()) return;
        int count = checked.size();
        new AlertDialog.Builder(this).setTitle("删除所选托管记录？")
                .setMessage("将移除 " + count + " 条托管记录，不会删除音乐文件。")
                .setNegativeButton("取消", null).setPositiveButton("删除记录", (d, w) -> {
                    for (String key : new HashSet<>(checked)) journal.remove(key);
                    checked.clear();
                    rows.removeIf(row -> !journal.has(Uri.parse(row.optString("uri"))));
                    adapter.notifyDataSetChanged();
                    refreshSelectionControls(rows, checked, summary, selectAll, list, dialog);
                    if (rows.isEmpty()) dialog.dismiss();
                    toast("已删除 " + count + " 条托管记录，音乐文件已保留");
                }).show();
    }

    private void showHostingJobDetails(org.json.JSONObject row, List<org.json.JSONObject> rows, Set<String> checked,
                                       ArrayAdapter<org.json.JSONObject> adapter, TextView summary,
                                       Button selectAll, android.widget.ListView list, AlertDialog parentDialog) {
        Uri uri = Uri.parse(row.optString("uri"));
        AlertDialog.Builder details = new AlertDialog.Builder(this).setTitle(row.optString("name"))
                .setMessage(row.optString("state") + "\n" + row.optString("detail")).setNegativeButton("关闭", null);
        if (!"完成".equals(row.optString("state"))) details.setPositiveButton(
                reviews.containsKey(uri) ? "查看缺项" : "继续处理", (dlg, w) -> {
                    if (task != null) { toast("请等当前操作结束后再试"); return; }
                    if (!jobScope().equals(row.optString("scope"))) { toast("请先切回此任务使用的音乐目录"); return; }
                    if (reviews.containsKey(uri)) showReviewCards(new ArrayList<>(java.util.Collections.singleton(uri)));
                    else retryJob(row, uri);
                });
        AlertDialog detailDialog = details.setNeutralButton("移除记录", null).show();
        detailDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                new AlertDialog.Builder(this).setTitle("移除托管记录？")
                        .setMessage("只移除这条记录，不会删除音乐文件。")
                        .setNegativeButton("取消", null).setPositiveButton("移除记录", (d, w) -> {
                            journal.remove(uri.toString());
                            rows.remove(row);
                            checked.remove(uri.toString());
                            adapter.notifyDataSetChanged();
                            refreshSelectionControls(rows, checked, summary, selectAll, list, parentDialog);
                            detailDialog.dismiss();
                        }).show());
        MusicPanel.style(detailDialog);
    }

    private void retryJob(org.json.JSONObject row, Uri uri) {
        boolean download = row.optBoolean("download");
        boolean fetch = lyrics.isChecked(), meta = metadata.isChecked(), names = infer.isChecked();
        work("正在继续托管任务", () -> {
            android.content.ContentResolver resolver = getContentResolver();
            List<AudioFolders.Item> candidates = download
                    ? AudioFolders.scanDownloads(resolver, downloadSourceDir, true, scanDir, saveDir, archiveDir)
                    : AudioFolders.scan(resolver, scanDir, saveDir, archiveDir, downloadSourceDir);
            for (AudioFolders.Item item : candidates) {
                if (!uri.equals(item.uri)) continue;
                String version = AudioFolders.fingerprint(resolver,item);
                try {
                    if (download) {
                        if (!row.optString("version",version).equals(version)) throw new IOException("下载文件已变更，请重新扫描下载目录");
                        if ("zip".equals(item.extension)) {
                            AlbumZip.unpack(this,item,scanDir,version);
                            dismissDownloadRow(uri);
                        } else if (AudioFolders.moveDownload(resolver,item,scanDir).removed) dismissDownloadRow(uri);
                        journal.record(item,jobScope(),true,version,"完成","已移入临时目录");
                        return () -> scan("已移入临时目录");
                    }
                    BatchResults batch = new BatchResults();
                    processAudio(item,saveDir,archiveDir,fetch,meta,names,false,false,true,batch);
                    return () -> scan(batch.summary(false));
                } catch (LocalLibrary.Pending pending) {
                    journal.record(item,jobScope(),false,version,"缺项待确认",pending.getMessage());
                    return () -> showStatus(pending.getMessage());
                } catch (Exception failure) {
                    journal.record(item,jobScope(),download,version,"处理失败",reason(failure));
                    throw failure;
                }
            }
            throw new IOException("原文件已移走或删除，可移除此任务记录");
        });
    }

    private void scanDownloadSource() {
        if (task != null) return;
        Uri input = downloadSourceDir;
        if (input == null) {
            if (Build.VERSION.SDK_INT < 30) {
                chooseFolder(DOWNLOAD_SOURCE_FOLDER);
                return;
            }
            if (!Environment.isExternalStorageManager()) {
                new AlertDialog.Builder(this).setTitle("访问本机下载目录")
                        .setMessage("扫描本机「下载」目录需要开启系统的「所有文件访问权限」。也可以单独授权其他文件夹。")
                        .setNegativeButton("取消", null)
                        .setNeutralButton("选择其他文件夹", (dialog, which) -> chooseFolder(DOWNLOAD_SOURCE_FOLDER))
                        .setPositiveButton("前往授权", (dialog, which) -> requestDownloadAccess()).show();
                return;
            }
        }
        Uri output = scanDir, perfect = saveDir, archive = archiveDir;
        receivingDownloads = true;
        showDownloadStatus("正在扫描下载目录");
        work("正在扫描下载目录", () -> {
            List<AudioFolders.Item> found = AudioFolders.scanDownloads(getContentResolver(), input, true, output, perfect, archive);
            List<AudioFolders.Item> albums = new ArrayList<>();
            int already = 0, ignoredZip = 0;
            for (java.util.Iterator<AudioFolders.Item> it = found.iterator(); it.hasNext();) {
                AudioFolders.Item item = it.next();
                if (!item.extension.equals("zip")) continue;
                String version = AudioFolders.fingerprint(getContentResolver(), item);
                if (!AlbumZip.hasSupportedAudio(this, item, version)) {
                    it.remove();
                    ignoredZip++;
                    continue;
                }
                if (output != null && AlbumZip.imported(this, item, output, version)) {
                    it.remove();
                    already++;
                } else albums.add(item);
            }
            String summary = "找到 " + (found.size() - albums.size()) + " 首音频 · " + albums.size() + " 个 ZIP"
                    + (already == 0 ? "" : " · 已导入过 " + already + " 个 ZIP")
                    + (ignoredZip == 0 ? "" : " · 已忽略非音乐或无效 ZIP " + ignoredZip + " 个");
            return () -> {
                downloadedFiles = found;
                Set<Uri> available = new HashSet<>();
                for (AudioFolders.Item item : found) available.add(item.uri);
                downloadSelection.retainAll(available);
                visibleDownloads = PAGE_SIZE;
                renderDownloadedFiles();
                showStatus("");
                showDownloadStatus(summary);
                if (!albums.isEmpty()) offerAlbums(albums);
            };
        });
    }

    private void offerAlbums(List<AudioFolders.Item> albums) {
        String[] names = new String[albums.size()];
        boolean[] checked = new boolean[names.length];
        java.util.Arrays.fill(checked, true);
        for (int i = 0; i < names.length; i++) names[i] = albums.get(i).relativeName;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("检测到 " + names.length + " 个 ZIP 文件")
                .setMultiChoiceItems(names, checked, (d, i, on) -> checked[i] = on)
                .setNegativeButton("暂不导入", null)
                .setPositiveButton("解压到临时目录", (d, w) -> {
                    List<AudioFolders.Item> chosen = new ArrayList<>();
                    for (int i = 0; i < names.length; i++) if (checked[i]) chosen.add(albums.get(i));
                    if (chosen.isEmpty()) return;
                    if (scanDir == null) {
                        downloadSelection.clear();
                        for (AudioFolders.Item item : chosen) downloadSelection.add(item.uri);
                        renderDownloadedFiles();
                        chooseFolder(DOWNLOAD_FOLDER);
                    } else transferDownloads(java.util.Collections.emptyList(), chosen, shouldEnrichDownloads());
                }).create();
        showReviewDialog(dialog);
    }

    private void requestDownloadAccess() {
        try {
            Intent access = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(access, DOWNLOAD_ACCESS);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            hostingPermissionPending = false;
            chooseFolder(DOWNLOAD_SOURCE_FOLDER);
        }
    }

    private void renderDownloadedFiles() {
        downloadRows.removeAllViews();
        for (int i = 0; i < Math.min(visibleDownloads, downloadedFiles.size()); i++) {
            AudioFolders.Item item = downloadedFiles.get(i);
            CheckBox file = fileCheckBox(item, downloadSelection);
            add(downloadRows, file, 0);
            divider(downloadRows, 0);
        }
        if (visibleDownloads < downloadedFiles.size()) {
            add(downloadRows, button("显示更多", false, () -> {
                visibleDownloads += PAGE_SIZE;
                renderDownloadedFiles();
            }), 8);
        }
        updateActions();
    }

    private void dismissDownloadRow(Uri uri) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            downloadSelection.remove(uri);
            if (downloadedFiles.removeIf(item -> item.uri.equals(uri))) renderDownloadedFiles();
        });
    }

    private void confirmMoveDownloads() {
        if (task != null || downloadSelection.isEmpty()) return;
        if (scanDir == null) {
            chooseFolder(DOWNLOAD_FOLDER);
            return;
        }
        try {
            if (AudioFolders.sameDownloadFolder(downloadSourceDir, scanDir)) {
                showDownloadStatus("下载目录与临时目录相同，请选择不同的目录");
                return;
            }
        } catch (IOException error) {
            showDownloadStatus(reason(error));
            return;
        }
        List<AudioFolders.Item> items = new ArrayList<>();
        boolean hasZip = false;
        for (AudioFolders.Item item : downloadedFiles) {
            if (downloadSelection.contains(item.uri)) {
                items.add(item);
                hasZip |= item.extension.equals("zip");
            }
        }
        boolean automatic = shouldEnrichDownloads();
        new AlertDialog.Builder(this).setTitle(hasZip ? "导入到临时目录" : automatic ? "移动并补全音频" : "移入临时目录")
                .setMessage(hasZip ? "ZIP 解压到 " + AudioFolders.label(scanDir) + "，保留原包。单独勾选的音频将移入该目录。"
                        : "将 " + items.size() + " 首音频移至 " + AudioFolders.label(scanDir)
                        + "。写入成功后会删除来源文件。")
                .setNegativeButton("取消", null)
                .setPositiveButton(hasZip ? "导入" : automatic ? "移动并补全" : "移动", (dialog, which) ->
                        transferDownloads(java.util.Collections.emptyList(), items, automatic)).show();
    }

    private void showCleanLinks(String input) {
        List<URI> links = ShareLinks.tracks(input, sourceHead(selectedSource));
        List<String> urls = new ArrayList<>(links.size());
        for (URI link : links) urls.add(link.toString());
        cleanLinks = String.join("\n", urls);
        copyLinks.setEnabled(task == null && !urls.isEmpty());
        openWebsite.setText(urls.isEmpty() || downloadWebsite() == null ? "打开音源网站" : "复制链接并打开网站");
        linkPreview.setVisibility(input.trim().isEmpty() ? View.GONE : View.VISIBLE);
        linkPreview.setTextColor(urls.isEmpty() ? AMBER_INK : ACCENT);
        linkPreview.setBackground(shape(urls.isEmpty() ? AMBER_TINT : TINT, Color.TRANSPARENT));
        if (urls.isEmpty()) linkPreview.setText("未识别到链接，请检查当前音源的去头规则");
        else linkPreview.setText(urls.get(0) + (urls.size() > 1 ? "\n共 " + urls.size() + " 条单曲链接" : ""));
    }

    private void copyCleanLinks() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null || cleanLinks.isEmpty()) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("歌曲链接", cleanLinks));
        if (android.os.Build.VERSION.SDK_INT < 33) toast("已复制整理后的链接");
    }

    private void sourceSettings() {
        sourceSettings(false);
    }

    private final class SourceDraft {
        String name, browser, address, head;

        SourceDraft(WebsiteSource source) {
            name = sourceName(source);
            browser = sourceBrowser(source);
            address = sourceAddress(source);
            head = sourceHead(source);
        }
    }

    private String browserLabel(List<SourceBrowsers.Entry> installed, String pkg) {
        for (SourceBrowsers.Entry entry : installed) if (entry.pkg.equals(pkg)) return entry.label;
        return "原浏览器不可用";
    }

    private void pickSourceBrowser(SourceDraft draft, Button button) {
        List<SourceBrowsers.Entry> installed = SourceBrowsers.available(getPackageManager());
        String[] labels = new String[installed.size()];
        int checked = -1;
        for (int i = 0; i < installed.size(); i++) {
            SourceBrowsers.Entry entry = installed.get(i);
            labels[i] = entry.label;
            if (entry.pkg.equals(draft.browser)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle("选择浏览器")
                .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                    SourceBrowsers.Entry choice = installed.get(index);
                    draft.browser = choice.pkg;
                    button.setText(choice.label);
                    dialog.dismiss();
                }).setNegativeButton("取消", null).show();
    }

    private void sourceSettings(boolean needsAddress) {
        LinearLayout form = dialogForm();
        form.setFocusableInTouchMode(true);
        RadioGroup picker = sourcePicker(selectedSource);
        add(form, picker, 4);
        EnumMap<WebsiteSource,SourceDraft> drafts = new EnumMap<>(WebsiteSource.class);
        for (WebsiteSource source : WebsiteSource.values()) drafts.put(source, new SourceDraft(source));
        WebsiteSource[] editing = {selectedSource};
        List<SourceBrowsers.Entry> installed = SourceBrowsers.available(getPackageManager());
        EditText name = field(form, "音源名称", "", 1, 32);
        add(form, heading("打开网站的浏览器", 14), 10);
        Button browser = new Button(this);
        configureButton(browser, "", false, () -> pickSourceBrowser(drafts.get(editing[0]), browser));
        browser.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        browser.setSingleLine(true);
        browser.setEllipsize(TextUtils.TruncateAt.END);
        browser.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron, 0);
        add(form, browser, 5);
        EditText address = field(form, "音源网址", "", 1, 2048);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText head = field(form, "移除固定开头", "", 2, 800);
        head.setHint("可留空");
        Runnable readFields = () -> {
            WebsiteSource source = editing[0];
            SourceDraft draft = drafts.get(source);
            draft.name = source.displayName(name.getText().toString());
            draft.address = address.getText().toString();
            draft.head = head.getText().toString();
            setSourceLabel(picker.findViewWithTag(source), draft.name);
        };
        Runnable showFields = () -> {
            WebsiteSource source = editing[0];
            SourceDraft draft = drafts.get(source);
            name.setText(draft.name);
            name.setHint(source.label);
            browser.setText(browserLabel(installed, draft.browser));
            address.setText(draft.address);
            address.setError(null);
            head.setText(draft.head);
            setSourceLabel(picker.findViewWithTag(source), draft.name);
        };
        showFields.run();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("音源设置").setView(dialogScroll(form))
                .setNegativeButton("取消", null).setNeutralButton("恢复默认", null).setPositiveButton("保存", null).create();
        dialog.show();
        picker.setOnCheckedChangeListener((group, id) -> {
            readFields.run();
            editing[0] = (WebsiteSource) group.findViewById(id).getTag();
            showFields.run();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            WebsiteSource source = editing[0];
            SourceDraft draft = drafts.get(source);
            draft.name = source.label;
            draft.address = source.defaultAddress();
            draft.head = source.defaultHead();
            draft.browser = "";
            showFields.run();
            toast("点击保存即可恢复「" + source.label + "」的默认设置");
        });
        if (needsAddress) {
            address.requestFocus();
            address.setError(selectedSource == WebsiteSource.CUSTOM ? "请先填写自定义音源网址" : "请检查音源网址");
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            readFields.run();
            SharedPreferences.Editor changes = prefs.edit();
            for (WebsiteSource source : WebsiteSource.values()) {
                SourceDraft draft = drafts.get(source);
                String website = draft.address.trim();
                try {
                    if (!website.isEmpty() || source != WebsiteSource.CUSTOM) website = ShareLinks.website(website).toASCIIString();
                } catch (IllegalArgumentException invalid) {
                    picker.check(picker.findViewWithTag(source).getId());
                    address.setError(invalid.getMessage());
                    address.requestFocus();
                    return;
                }
                changes.putString("address_" + source.name(), website).putString("head_" + source.name(), draft.head)
                        .putString("name_" + source.name(), draft.name).putString("browser_" + source.name(), draft.browser);
            }
            selectedSource = editing[0];
            changes.putString("website_source", selectedSource.name()).apply();
            for (WebsiteSource source : WebsiteSource.values())
                setSourceLabel(sourceChoices.findViewWithTag(source), drafts.get(source).name);
            sourceChoices.check(sourceChoices.findViewWithTag(selectedSource).getId());
            refreshSource();
            dialog.dismiss();
        });
    }

    private String websiteLabel() {
        URI website = downloadWebsite();
        return website == null ? (sourceAddress(selectedSource).isEmpty() ? "尚未设置自定义网址" : "音源网址需要修改") : website.getRawAuthority();
    }

    private void refreshSource() {
        websiteHost.setText(websiteLabel());
        showCleanLinks(shareInput.getText().toString());
    }

    private void downloadSettings() {
        LinearLayout form = dialogForm();
        DirectoryButton folder = directoryRow(form, "原始音乐临时目录", () -> chooseFolder(DOWNLOAD_FOLDER));
        folder.setPath(AudioFolders.label(scanDir));
        CheckBox automatic = option("手动导入后自动补全", "automatic", false);
        add(form, automatic, 10);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("下载接收设置")
                .setView(dialogScroll(form)).setPositiveButton("完成", (closed, which) -> {
                    if (!pendingShares.isEmpty() && scanDir != null) confirmShare();
                }).create();
        dialog.show();
        folder.setOnClickListener(view -> {
            dialog.dismiss();
            chooseFolder(DOWNLOAD_FOLDER);
        });
    }

    private void receive(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        if ("text/plain".equals(intent.getType()) && Intent.ACTION_SEND.equals(action)) {
            try {
                CharSequence share = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (share != null) {
                    shareInput.setText(share.toString());
                    mainScroll.post(() -> mainScroll.smoothScrollTo(0, 0));
                }
            } catch (android.os.BadParcelableException | ClassCastException invalid) { toast("无法读取分享文本"); }
            return;
        }
        pendingShares.clear();
        try {
            if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                List<?> shared = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (shared != null) for (Object value : shared) acceptShare(value);
            } else acceptShare(intent.getParcelableExtra(Intent.EXTRA_STREAM));
        } catch (android.os.BadParcelableException | ClassCastException invalid) {
            pendingShares.clear();
        }
        if (pendingShares.isEmpty()) { toast("没有可读取的音频分享"); return; }
        offerShare();
    }

    private void acceptShare(Object value) {
        if (!(value instanceof Uri)) return;
        Uri uri = (Uri)value;
        if ("content".equals(uri.getScheme()) && !TextUtils.isEmpty(uri.getAuthority()) && !pendingShares.contains(uri))
            pendingShares.add(uri);
    }

    private void offerShare() {
        if (pendingShares.isEmpty()) return;
        if (scanDir == null) chooseFolder(DOWNLOAD_FOLDER);
        else confirmShare();
    }

    private void confirmShare() {
        if (pendingShares.isEmpty() || task != null) return;
        boolean automatic = shouldEnrichDownloads();
        new AlertDialog.Builder(this).setTitle(automatic ? "接收并补全音频" : "接收音频")
                .setMessage(pendingShares.size() + " 个文件 · " + AudioFolders.label(scanDir))
                .setNegativeButton("取消", (dialog, which) -> pendingShares.clear())
                .setPositiveButton(automatic ? "保存并补全" : "保存", (dialog, which) -> receiveFiles(automatic)).show();
    }

    private void receiveFiles(boolean automatic) {
        List<Uri> shared = new ArrayList<>(pendingShares);
        pendingShares.clear();
        transferDownloads(shared, java.util.Collections.emptyList(), automatic);
    }

    private boolean shouldEnrichDownloads() {
        return prefs.getBoolean("automatic", false) && (lrcOnly.isChecked()
                ? besideAudio.isChecked() || saveDir != null : archiveConfigurationReady());
    }

    private void transferDownloads(List<Uri> shared, List<AudioFolders.Item> toMove, boolean automatic) {
        boolean moving = !toMove.isEmpty();
        String verb = moving ? "移动" : "接收";
        Uri target = scanDir, archive = archiveDir;
        boolean only = lrcOnly.isChecked(), beside = only && besideAudio.isChecked();
        Uri output = beside ? target : saveDir;
        boolean fetch = lyrics.isChecked(), fetchMetadata = metadata.isChecked(), inferNames = infer.isChecked();
        clearOutputRecords();
        receivingDownloads = true;
        List<Uri> inputs = new ArrayList<>(shared);
        for (AudioFolders.Item item : toMove) inputs.add(item.uri);
        showDownloadStatus("正在" + verb + " " + inputs.size() + " 个文件");
        work("正在" + verb + "音频", () -> {
            int transferred = 0, copiedOnly = 0, transferFailures = 0, albums = 0;
            Set<Uri> removed = new HashSet<>();
            BatchResults batch = new BatchResults();
            try {
                for (int i = 0; i < inputs.size(); i++) {
                    checkCancelled();
                    Uri uri = inputs.get(i);
                    String name = moving ? toMove.get(i).name : "音频";
                    Uri saved;
                    try {
                        if (moving && toMove.get(i).extension.equals("zip")) {
                            AudioFolders.Item album = toMove.get(i);
                            Uri folder = AlbumZip.unpack(this, album, target, AudioFolders.fingerprint(getContentResolver(), album));
                            dismissDownloadRow(uri);
                            if (folder != null) {
                                albums++;
                                if (automatic) {
                                    for (AudioFolders.Item track : AudioFolders.scan(getContentResolver(), folder)) {
                                        checkCancelled();
                                        try {
                                            processAudio(track, output, archive, fetch, fetchMetadata, inferNames, only, beside, false, batch);
                                        } catch (Exception error) {
                                            checkCancelled();
                                            reportError(track.name, error);
                                            batch.failed++;
                                        }
                                    }
                                }
                            }
                            continue;
                        }
                        if (moving) {
                            AudioFolders.DownloadMove result = AudioFolders.moveDownload(getContentResolver(), toMove.get(i), target);
                            saved = result.destination;
                            if (result.removed) removed.add(uri);
                            else copiedOnly++;
                        } else {
                            AudioFolders.Item source = AudioFolders.fromUri(getContentResolver(), uri);
                            name = source.name;
                            try (InputStream in = getContentResolver().openInputStream(uri)) {
                                if (in == null) throw new IOException("无法读取分享的音频");
                                saved = AudioFolders.save(getContentResolver(), in, target, name, source.extension);
                            }
                        }
                        transferred++;
                    } catch (Exception error) {
                        checkCancelled();
                        reportError(name, error);
                        transferFailures++;
                        continue;
                    }
                    if (automatic) {
                        try {
                            processAudio(AudioFolders.fromUri(getContentResolver(), saved, AudioFolders.directoryId(target)), output, archive,
                                    fetch, fetchMetadata, inferNames, only, beside, false, batch);
                        } catch (Exception error) {
                            checkCancelled();
                            reportError(name, error);
                            batch.failed++;
                        }
                    }
                }
            } finally {
                if (!removed.isEmpty()) runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    downloadedFiles.removeIf(item -> removed.contains(item.uri));
                    downloadSelection.removeAll(removed);
                    renderDownloadedFiles();
                });
            }
            String summary;
            if (moving) {
                summary = "已移动 " + removed.size() + " 首"
                        + (albums == 0 ? "" : " · 已解压 " + albums + " 张专辑")
                        + (copiedOnly > 0 ? " · 已复制但未删除来源 " + copiedOnly + " 首" : "");
            } else {
                summary = "已接收 " + transferred + " 首";
            }
            if (transferFailures > 0) summary += " · " + verb + "失败 " + transferFailures + " 首";
            String message = automatic ? summary + " · " + batch.summary(only) : summary;
            return () -> {
                if (moving) {
                    downloadSelection.clear();
                    renderDownloadedFiles();
                }
                showDownloadStatus(message);
                showStatus(message);
                scan(message);
            };
        });
    }

    private Uri savedDirectory(int index) {
        String value = prefs.getString(DIR_KEYS[index], null);
        return value == null ? null : Uri.parse(value);
    }

    private void chooseFolder(int request) {
        Uri existing = request == SETUP_PARENT ? null : request == ARCHIVE_FOLDER ? archiveDir
                : request == DOWNLOAD_SOURCE_FOLDER ? downloadSourceDir
                : request == SAVE_FOLDER ? saveDir : scanDir;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (existing != null) {
            picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUriUsingTree(
                    existing, AudioFolders.directoryId(existing)));
        } else {
            picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    request == SETUP_PARENT ? "primary:Music" : request == DOWNLOAD_SOURCE_FOLDER ? "primary:Download" : "primary:"));
        }
        launchPicker(picker, request);
    }

    private void offerDirectorySetup() {
        if (scanDir != null && archiveDir != null && saveDir != null) {
            toast("三个音乐目录均已配置");
            return;
        }
        new AlertDialog.Builder(this).setTitle("一键配置音乐目录")
                .setMessage("请选择一个父文件夹。应用将为尚未配置的目录创建或使用以下同名文件夹：\n\n"
                        + "原始音乐临时目录：音源下载移入歌曲，音乐补全从这里扫描。\n\n"
                        + "原始音乐存放目录：归档补全前的原文件。\n\n"
                        + "完美音乐存放目录：保存补全后的歌曲和歌词。\n\n已选择的目录会保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认配置", (d, w) -> chooseFolder(SETUP_PARENT)).show();
    }

    private void configureDirectories(Uri parent) {
        Uri pending = scanDir, archive = archiveDir, library = saveDir, downloads = downloadSourceDir;
        work("正在配置音乐目录", () -> {
            try {
                for (Uri existing : new Uri[]{pending, archive, library, downloads}) {
                    if (AudioFolders.same(parent, existing))
                        throw new IOException("请选择独立于已有音乐目录的父文件夹");
                }
                Uri[] dirs = {pending, archive, library};
                String[] names = {"原始音乐临时目录", "原始音乐存放目录", "完美音乐存放目录"};
                for (int i = 0; i < dirs.length; i++) {
                    if (dirs[i] != null) continue;
                    Uri child = AudioFolders.ensureDirectory(getContentResolver(), parent, names[i]);
                    for (Uri dir : dirs) {
                        if (AudioFolders.same(child, dir)) throw new IOException(names[i] + "已用于其他用途，请选择其他父文件夹");
                    }
                    if (AudioFolders.sameDownloadFolderUnchecked(downloads, child)) throw new IOException("所选目录与下载目录冲突");
                    dirs[i] = child;
                }
                return () -> {
                    prefs.edit().putString(DIR_KEYS[0], dirs[0].toString()).remove(DIR_KEYS[2])
                            .putString(DIR_KEYS[4], dirs[1].toString()).putString(DIR_KEYS[1], dirs[2].toString()).apply();
                    scanDir = dirs[0];
                    archiveDir = dirs[1];
                    saveDir = dirs[2];
                    updateDirectories();
                    toast("音乐目录已配置");
                    scan("音乐目录已配置");
                };
            } catch (Exception failure) {
                return () -> {
                    releaseUnusedPermission(parent);
                    String message = "目录配置未完成 · " + reason(failure);
                    showStatus(message);
                    toast(message);
                };
            }
        });
    }

    private void launchPicker(Intent picker, int request) {
        // Some ColorOS releases route the implicit picker to a provider that exits on internal storage.
        for (String packageName : new String[]{"com.android.documentsui", "com.google.android.documentsui"}) {
            try {
                startActivityForResult(new Intent(picker).setPackage(packageName), request);
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException ignored) {}
        }
        try {
            startActivityForResult(picker, request);
        } catch (android.content.ActivityNotFoundException | SecurityException missing) {
            toast("找不到系统文件选择器");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == EXPORT_RECOVERY) {
            String selected = recoveryName;
            recoveryName = null;
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            Uri folder = data.getData();
            if (task != null) { toast("当前任务结束后可再次导出备份"); return; }
            for (java.io.File file : RecoveryCopies.list(this)) {
                if (!file.getName().equals(selected)) continue;
                work("正在导出原件", () -> {
                    RecoveryCopies.export(this, file, folder);
                    return () -> {
                        showStatus("备份已导出到 " + path(folder));
                        toast("备份已导出并校验");
                    };
                });
                return;
            }
            toast("找不到该备份");
            return;
        }
        if (request == DOWNLOAD_ACCESS) {
            boolean forHosting = hostingPermissionPending;
            hostingPermissionPending = false;
            if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
                if (forHosting) {
                    hostingHandler.post(() -> {
                        hosting.setChecked(true);
                        startHosting();
                    });
                } else scanDownloadSource();
            }
            return;
        }
        if (request == PICK_COVER) {
            if (tagEditor != null && result == RESULT_OK && data != null && data.getData() != null) {
                tagEditor.pickCover(data.getData());
            }
            return;
        }
        if (request == PICK_DOWNLOADED && result == RESULT_OK && data != null) {
            pendingShares.clear();
            ClipData clip = data.getClipData();
            if (clip == null) acceptShare(data.getData());
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) acceptShare(clip.getItemAt(i).getUri());
            }
            offerShare();
            return;
        }
        if (request == DOWNLOAD_FOLDER && result != RESULT_OK) pendingShares.clear();
        if ((request < SCAN_FOLDER || request > DOWNLOAD_FOLDER) && request != DOWNLOAD_SOURCE_FOLDER
                && request != ARCHIVE_FOLDER && request != SETUP_PARENT) return;
        if (result != RESULT_OK || data == null) return;
        Uri tree = data.getData();
        if (tree == null || !DocumentsContract.isTreeUri(tree)) return;
        int modes = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if ((modes & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0
                || (modes & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0) {
            showFolderError(request, "所选文件夹没有所需权限");
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(tree, modes);
        } catch (SecurityException denied) {
            showFolderError(request, "无法保留该文件夹授权，请重新选择");
            return;
        }
        if (request == SETUP_PARENT) {
            configureDirectories(tree);
            return;
        }
        int index = request == ARCHIVE_FOLDER ? 4 : request == DOWNLOAD_SOURCE_FOLDER ? 3
                : request == SAVE_FOLDER ? 1 : 0;
        selectDirectory(index, tree);
    }

    private void selectDirectory(int index, Uri tree) {
        String[] labels = {"原始音乐临时目录", "完美音乐存放目录", "", "下载目录", "原始音乐存放目录"};
        Uri[] folders = {scanDir, saveDir, null, downloadSourceDir, archiveDir};
        List<String> owners = new ArrayList<>();
        boolean processingOverlap = false;
        boolean downloadOverlap = false;
        for (int role : new int[]{0, 1, 3, 4}) {
            if (role == index) continue;
            boolean matches = role == 3 ? AudioFolders.sameDownloadFolderUnchecked(downloadSourceDir, tree)
                    : index == 3 ? AudioFolders.sameDownloadFolderUnchecked(tree, folders[role])
                    : AudioFolders.same(tree, folders[role]);
            if (!matches) continue;
            owners.add("「" + labels[role] + "」");
            if (role == 3 || index == 3) downloadOverlap = true;
            else if (role == 0 || index == 0) processingOverlap = true;
        }
        if (owners.isEmpty() || AudioFolders.same(tree, folders[index]) || tree == null && folders[index] == null) {
            applyDirectory(index, tree);
            return;
        }
        String location = tree == null ? "下载（本机）" : path(tree);
        String message = location + "\n\n" + String.join("、", owners) + "正在使用此文件夹。坚持替换后，「"
                + labels[index] + "」也将使用它。";
        if (processingOverlap) message += "\n\n临时目录与存放目录分开后才能继续扫描补全。";
        if (downloadOverlap) message += "\n\n下载目录与音乐目录分开后才能开启临时托管。";
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("文件夹已被使用").setMessage(message)
                .setNegativeButton("取消", null).setPositiveButton("坚持替换", (d, w) -> applyDirectory(index, tree)).create();
        dialog.setOnDismissListener(d -> releaseUnusedPermission(tree));
        dialog.show();
    }

    private void applyDirectory(int index, Uri tree) {
        Uri previous = index == 0 ? scanDir : savedDirectory(index);
        SharedPreferences.Editor changes = prefs.edit();
        if (tree == null) changes.remove(DIR_KEYS[index]);
        else changes.putString(DIR_KEYS[index], tree.toString());
        Uri legacyDownload = index == 0 ? savedDirectory(2) : null;
        if (index == 0) changes.remove(DIR_KEYS[2]);
        changes.apply();
        if (index == 0) scanDir = tree;
        if (index == 1) saveDir = tree;
        if (index == 3) downloadSourceDir = tree;
        if (index == 4) archiveDir = tree;
        releaseUnusedPermission(previous);
        releaseUnusedPermission(legacyDownload);
        updateDirectories();
        if (index == 3) {
            resetDownloadFiles();
            scan();
        } else {
            boolean continueMove = index == 0 && previous == null && !downloadSelection.isEmpty();
            if (index == 0) {
                selected.clear();
                files.clear();
                renderFiles();
                if (!continueMove) resetDownloadFiles();
            }
            if (!pendingShares.isEmpty() && scanDir != null) confirmShare();
            else if (continueMove) confirmMoveDownloads();
            else scan();
        }
    }

    private void showFolderError(int request, String message) {
        if (request == DOWNLOAD_FOLDER || request == DOWNLOAD_SOURCE_FOLDER) showDownloadStatus(message);
        else showStatus(message);
    }

    private void releaseUnusedPermission(Uri previous) {
        if (previous == null || AudioFolders.sameGrant(previous, scanDir) || AudioFolders.sameGrant(previous, saveDir)
                || AudioFolders.sameGrant(previous, archiveDir) || AudioFolders.sameGrant(previous, downloadSourceDir)) return;
        if (TagUndo.usesGrant(this, previous)) return;
        for (Review review : reviews.values()) {
            if (AudioFolders.sameGrant(previous, review.item.uri) || AudioFolders.sameGrant(previous, review.output)
                    || AudioFolders.sameGrant(previous, review.archive)) return;
        }
        for (String key : laterPrefs().getAll().keySet()) {
            Uri file = Uri.parse(key);
            if (DocumentsContract.isTreeUri(file) && AudioFolders.sameGrant(previous, file)) return;
        }
        for (android.content.UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
            if (!AudioFolders.sameGrant(previous, permission.getUri())) continue;
            int flags = (permission.isReadPermission() ? Intent.FLAG_GRANT_READ_URI_PERMISSION : 0)
                    | (permission.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
            try { getContentResolver().releasePersistableUriPermission(permission.getUri(), flags); }
            catch (SecurityException ignored) {}
        }
    }

    private void updateDirectories() {
        scanFolder.setPath(AudioFolders.label(scanDir));
        saveFolder.setPath(AudioFolders.label(saveDir));
        archiveFolder.setPath(AudioFolders.label(archiveDir));
        downloadFolder.setPath(AudioFolders.label(scanDir));
        downloadSourceFolder.setPath(downloadSourceDir == null ? "下载（本机）" : AudioFolders.label(downloadSourceDir));
        updateActions();
    }

    private void scan() { scan(""); }

    private void scan(String successStatus) {
        if (scanDir == null || task != null) return;
        Uri input = scanDir, output = saveDir, archive = archiveDir, downloads = downloadSourceDir;
        work("正在扫描音频", () -> {
            List<AudioFolders.Item> found = AudioFolders.scanPending(getContentResolver(), input, output, archive,
                    AudioFolders.same(input, downloads) ? null : downloads);
            return () -> {
                setPendingFiles(found);
                showStatus(successStatus);
            };
        });
    }

    private void setPendingFiles(List<AudioFolders.Item> found) {
        files = found;
        Set<Uri> available = new HashSet<>();
        for (AudioFolders.Item item : files) available.add(item.uri);
        selected.retainAll(available);
        visibleCount = PAGE_SIZE;
        renderFiles();
    }

    private void renderFiles() {
        fileRows.removeAllViews();
        if (files.isEmpty()) {
            LinearLayout empty = column();
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(24), dp(16), dp(24));
            ImageView note = new ImageView(this);
            note.setImageResource(R.drawable.ic_note);
            note.setImageTintList(ColorStateList.valueOf(MUTED));
            note.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            empty.addView(note, new LinearLayout.LayoutParams(dp(28), dp(28)));
            TextView emptyLabel = text(scanDir == null ? "尚未选择临时目录" : "暂无待补全音乐", 13, MUTED);
            emptyLabel.setGravity(Gravity.CENTER);
            add(empty, emptyLabel, 10);
            add(fileRows, empty, 0);
        } else {
            for (int i = 0; i < Math.min(visibleCount, files.size()); i++) {
                AudioFolders.Item item = files.get(i);
                add(fileRows, fileCheckBox(item, selected), 0);
                divider(fileRows, 0);
            }
            if (visibleCount < files.size()) {
                add(fileRows, button("显示更多", false, () -> {
                    visibleCount += PAGE_SIZE;
                    renderFiles();
                }), 8);
            }
        }
        updateActions();
    }

    private void releaseHostedRow(Uri uri) {
        if (isDestroyed() || !hostedSelection.remove(uri)) return;
        CheckBox row = fileRows.findViewWithTag(uri);
        if (row != null) {
            row.setChecked(selected.contains(uri));
            row.setEnabled(true);
        }
        updateActions();
    }

    private CheckBox fileCheckBox(AudioFolders.Item item, Set<Uri> selection) {
        CheckBox file = new CheckBox(this);
        String title = item.name;
        int extensionStart = title.lastIndexOf('.');
        if (extensionStart > 0) title = title.substring(0, extensionStart);
        String detail = item.extension.toUpperCase(java.util.Locale.ROOT);
        int parentEnd = item.relativeName.lastIndexOf('/');
        if (parentEnd >= 0) detail += "  ·  " + item.relativeName.substring(0, parentEnd);
        SpannableString label = new SpannableString(title + "\n" + detail);
        label.setSpan(new ForegroundColorSpan(MUTED), title.length() + 1, label.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new RelativeSizeSpan(0.8f), title.length() + 1, label.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        file.setText(label);
        file.setContentDescription(item.relativeName);
        file.setTextSize(14);
        file.setTextColor(INK);
        file.setButtonTintList(controlColors());
        file.setMinHeight(dp(66));
        file.setMaxLines(3);
        file.setEllipsize(TextUtils.TruncateAt.END);
        file.setPaddingRelative(dp(4), dp(10), dp(8), dp(10));
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_checked}, ripple(TINT, Color.TRANSPARENT));
        background.addState(new int[0], ripple(Color.TRANSPARENT, Color.TRANSPARENT));
        file.setBackground(background);
        file.setTag(item.uri);
        boolean hosted = selection == selected && hostedSelection.contains(item.uri);
        file.setChecked(hosted || selection.contains(item.uri));
        file.setEnabled(!hosted);
        file.setOnCheckedChangeListener((view, checked) -> {
            if (task != null) {
                file.setChecked(selection.contains(item.uri) || selection == selected && hostedSelection.contains(item.uri));
                return;
            }
            if (checked) selection.add(item.uri);
            else selection.remove(item.uri);
            updateActions();
        });
        return file;
    }

    private void toggleAll() {
        if (selected.size() == files.size()) selected.clear();
        else for (AudioFolders.Item file : files) selected.add(file.uri);
        renderFiles();
    }

    private List<AudioFolders.Item> selectedItems() {
        List<AudioFolders.Item> items = new ArrayList<>();
        for (AudioFolders.Item file : files) if (selected.contains(file.uri)) items.add(file);
        return items;
    }

    private void confirmDeletePending() {
        Uri directory = scanDir;
        List<AudioFolders.Item> items = selectedItems();
        if (task != null || directory == null || items.isEmpty() || reviewDialog != null) return;
        String path = AudioFolders.label(directory);
        StringBuilder message = new StringBuilder("将从以下文件夹永久删除所选音频，此操作无法撤销。\n\n")
                .append(path.isEmpty() ? "内部存储" : path).append('\n');
        for (AudioFolders.Item item : items) message.append('\n').append(item.relativeName);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("删除 " + items.size() + " 首音乐？")
                .setMessage(message).setNegativeButton("取消", null)
                .setPositiveButton("永久删除", (d, w) -> deletePendingFiles(directory, items)).create();
        showReviewDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(0xffa43c32);
    }

    private void deletePendingFiles(Uri directory, List<AudioFolders.Item> items) {
        work("正在删除所选音频", () -> {
            Set<Uri> removed = new HashSet<>();
            int deleted = 0, missing = 0;
            List<String> failures = new ArrayList<>();
            try {
                for (AudioFolders.Item item : items) {
                    checkCancelled();
                    try {
                        if (AudioFolders.deletePendingAudio(getContentResolver(), directory, item)) deleted++;
                        else missing++;
                        removed.add(item.uri);
                        attemptedQueue.remove(item.uri);
                        coverAttempts.remove(item.uri);
                        nextCoverAttempt.remove(item.uri);
                    } catch (IOException | RuntimeException error) {
                        checkCancelled();
                        failures.add(item.relativeName + " · " + reason(error));
                    }
                }
            } finally {
                // Keep the list and drafts consistent even if the user stops a partially completed batch.
                if (!removed.isEmpty()) {
                    SharedPreferences.Editor receipts = getSharedPreferences("archive_pending", MODE_PRIVATE).edit();
                    for (Uri uri : removed) receipts.remove(uri.toString());
                    receipts.apply();
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        for (Uri uri : removed) clearReviewState(uri);
                        files.removeIf(file -> removed.contains(file.uri));
                        selected.removeAll(removed);
                        renderFiles();
                    });
                }
            }
            String summary = "已删除 " + deleted + " 首" + (missing == 0 ? "" : " · 原文件已不存在 " + missing + " 首")
                    + (failures.isEmpty() ? "" : " · 删除失败 " + failures.size() + " 首\n" + String.join("\n", failures));
            return () -> showStatus(summary);
        });
    }

    private void runEnrich() {
        boolean only = lrcOnly.isChecked(), beside = only && besideAudio.isChecked();
        Uri output = beside ? scanDir : saveDir;
        List<AudioFolders.Item> items = selectedItems();
        Uri archive = archiveDir;
        if (output == null || items.isEmpty() || (!only && !archiveConfigurationReady())) return;
        boolean fetch = lyrics.isChecked(), fetchMetadata = metadata.isChecked(), inferNames = infer.isChecked();
        Map<Uri, Review> previous = new HashMap<>(reviews);
        clearOutputRecords();
        work(only ? "正在准备导出歌词" : "正在补全音频", () -> {
            BatchResults batch = new BatchResults();
            Set<Uri> removed = new HashSet<>();
            for (AudioFolders.Item file : items) {
                checkCancelled();
                say("正在读取 · " + file.name);
                try {
                    processAudio(file, output, archive, fetch, fetchMetadata, inferNames, only, beside, false, batch);
                } catch (Exception error) {
                    checkCancelled();
                    if (previous.containsKey(file.uri) && reviewSourceMissing(file)) {
                        removed.add(file.uri);
                        continue;
                    }
                    reportError(file.name, error);
                    batch.failed++;
                }
            }
            String summary = batch.summary(only) + (removed.isEmpty() ? "" : " · 原文件已删除或移走 " + removed.size() + " 首");
            return () -> {
                if (!removed.isEmpty()) discardMissingReviews(previous, removed);
                showStatus(summary);
                if (!only) scan(summary);
            };
        });
    }

    private boolean archiveConfigurationReady() {
        if (scanDir == null || saveDir == null || archiveDir == null || AudioFolders.same(scanDir, saveDir)
                || AudioFolders.same(scanDir, archiveDir)) return false;
        for (android.content.UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
            if (AudioFolders.sameGrant(scanDir, permission.getUri()) && permission.isWritePermission()) return true;
        }
        return false;
    }

    private void processAudio(AudioFolders.Item file, Uri output, Uri archive, boolean fetch, boolean fetchMetadata,
                              boolean inferNames, boolean only, boolean beside, boolean hosted, BatchResults batch) throws Exception {
        if (only) {
            batch.add(report(LocalLibrary.enrich(this, file, output, fetch, fetchMetadata, inferNames,
                    true, beside, false, this::say)));
            return;
        }
        publishAudio(file, output, archive, fetch, fetchMetadata, inferNames, hosted, batch, null, null);
    }

    private void publishAudio(AudioFolders.Item file, Uri output, Uri archive, boolean fetch, boolean fetchMetadata,
                              boolean inferNames, boolean hosted, BatchResults batch, Review decision, TagEdit edits) throws Exception {
        android.content.ContentResolver resolver = getContentResolver();
        SharedPreferences receipts = getSharedPreferences("archive_pending", MODE_PRIVATE);
        String fingerprint = AudioFolders.fingerprint(resolver, file);
        if (decision != null && !decision.fingerprint.equals(fingerprint)) throw new IOException("原文件已变更，请重新扫描补全");
        String key = file.uri.toString();
        String expected = output + "\n" + fingerprint + "\n";
        String receipt = receipts.getString(key, "");
        LocalLibrary.Saved saved = null;
        if (receipt.startsWith(expected)) {
            Uri published = Uri.parse(receipt.substring(expected.length()));
            if (AudioFolders.receiptExists(resolver, published, AudioFolders.directoryId(output))) {
                saved = new LocalLibrary.Saved(published, file.name, "已保存补全音频");
                saved.parentId = AudioFolders.directoryId(output);
            }
        }
        if (saved == null) {
            try {
                saved = decision == null ? LocalLibrary.enrich(this, file, output, fetch, fetchMetadata, inferNames, false, false, hosted, this::say)
                        : LocalLibrary.saveTags(this, file, output, edits);
            } catch (LocalLibrary.Pending pending) {
                if (pending.draft == null) throw pending;
                Review review = new Review(file, output, archive, fingerprint, pending, fetchMetadata, fetch);
                persistReview(review);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    Review previous = reviews.put(file.uri, review);
                    boolean repeated = previous != null && fingerprint.equals(returnedReviews.get(file.uri))
                            && previous.pending.getMessage().equals(pending.getMessage());
                    if (previous != null) previous.pending.draft.delete();
                    if (!hosted || previous == null) {
                        reviewOffers.add(file.uri);
                        if (repeated) repeatedOffers.add(file.uri); else repeatedOffers.remove(file.uri);
                    }
                    updateReviewButtons();
                });
                if (hosted) throw pending;
                batch.pending++;
                return;
            }
            if (!receipts.edit().putString(key, expected + saved.uri).commit()) {
                report(saved);
                throw new IOException("无法记录补全结果，原音频已保留");
            }
        }
        if (decision != null) rememberMissing(saved.uri, saved.parentId, decision.metadata, decision.lyrics);
        else if (!saved.remaining.isEmpty()) {
            storeGaps(saved.uri, saved.parentId, saved.name, fetchMetadata, fetch, saved.remaining, true, saved.instrumental);
        }
        runOnUiThread(() -> removeReview(file.uri));
        String archiveStatus;
        try {
            checkCancelled();
            if (!fingerprint.equals(AudioFolders.fingerprint(resolver, file))) {
                throw new IOException("原文件已变动");
            }
            AudioFolders.DownloadMove moved = AudioFolders.archiveOriginal(resolver, file, archive, output);
            if (!moved.removed) throw new IOException("无法从临时目录移除原文件");
            receipts.edit().remove(key).apply();
            batch.archived++;
            archiveStatus = "已归档原文件";
        } catch (Exception error) {
            checkCancelled();
            batch.archiveFailed++;
            archiveStatus = "原文件仍在临时目录 · " + reason(error);
        }
        LocalLibrary.Saved result = new LocalLibrary.Saved(saved.uri, saved.name, saved.detail + " · " + archiveStatus);
        if (hosted || journal.has(file.uri)) {
            boolean incomplete = receipts.contains(key);
            journal.record(file, jobScope(), false, fingerprint, incomplete ? "已入库，待归档" : "完成", archiveStatus);
        }
        result.parentId = saved.parentId;
        result.remaining.addAll(saved.remaining);
        result.lookupUnavailable = saved.lookupUnavailable;
        batch.add(report(result));
    }

    private static final class BatchResults {
        int saved, exists, missing, failed, archived, archiveFailed, pending, partial, unverified;

        void add(LocalLibrary.Saved result) {
            if (result.lyricsOutput == LocalLibrary.LyricsOutput.EXISTS) exists++;
            else if (result.lyricsOutput == LocalLibrary.LyricsOutput.MISSING) missing++;
            else saved++;
            if (!result.remaining.isEmpty()) partial++;
            else if (result.lookupUnavailable) unverified++;
        }

        String summary(boolean lyricsOnly) {
            String status = lyricsOnly ? "已导出 " + saved + " 份 LRC · 已存在 " + exists + " · 未找到 " + missing
                    : "已保存 " + saved + " 首";
            if (archived > 0) status += " · 已归档 " + archived + " 首原音频";
            if (archiveFailed > 0) status += " · 归档失败 " + archiveFailed + " 首";
            if (partial > 0) status += " · 已入库待编辑 " + partial + " 首";
            if (unverified > 0) status += " · 查询未完成 " + unverified + " 首";
            if (pending > 0) status += " · 缺项待确认 " + pending + " 首";
            return status + " · 失败 " + failed + " 首";
        }
    }

    private LocalLibrary.Saved report(LocalLibrary.Saved saved) {
        return report(saved, null);
    }

    private LocalLibrary.Saved report(LocalLibrary.Saved saved, LinearLayout replacedEntry) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            if (replacedEntry != null) results.removeView(replacedEntry);
            if (results.getChildCount() >= 30) return;
            LinearLayout entry = result(saved.name, saved.detail, MUTED);
            if (saved.uri != null) add(entry, button("编辑输出文件标签", false, () ->
                    openOutputTagEditor(saved, entry)), 6);
        });
        return saved;
    }

    private void reportError(String name, Exception error) {
        runOnUiThread(() -> {
            if (!isDestroyed() && results.getChildCount() < 30) result(name, reason(error), 0xff923b31);
        });
    }

    private LinearLayout result(String title, String detail, int color) {
        LinearLayout entry = column();
        entry.setPadding(dp(12), dp(10), dp(12), dp(10));
        entry.setBackground(shape(PAPER, Color.TRANSPARENT));
        add(entry, heading(title, 14), 0);
        add(entry, text(detail, 13, color), 5);
        add(results, entry, 8);
        resultHeader.setVisibility(View.VISIBLE);
        return entry;
    }

    private void clearOutputRecords() {
        results.removeAllViews();
        resultHeader.setVisibility(View.GONE);
    }

    private interface EditorSave { void accept(TagEdit edits); }

    private void removeReview(Uri uri) {
        clearReviewState(uri);
        updateReviewButtons();
    }

    private void clearReviewState(Uri uri) {
        Review old = reviews.remove(uri);
        getSharedPreferences("review_index",0).edit().remove(uri.toString()).apply();
        if (old != null) old.pending.draft.delete();
        returnedReviews.remove(uri);
        reviewOffers.remove(uri);
        repeatedOffers.remove(uri);
    }

    private void persistReview(Review review) throws Exception {
        AudioFolders.Item item = review.item;
        LocalLibrary.Pending p = review.pending;
        org.json.JSONObject row = new org.json.JSONObject().put("name",item.name).put("relative",item.relativeName)
                .put("parent",item.parentId).put("out",review.output.toString()).put("archive",review.archive.toString())
                .put("fingerprint",review.fingerprint).put("metadata",review.metadata).put("lyrics",review.lyrics)
                .put("draft",p.draft.getName()).put("message",p.getMessage()).put("audit",p.audit)
                .put("title",p.title).put("artist",p.artist).put("retry",p.retry);
        if (!getSharedPreferences("review_index",0).edit().putString(item.uri.toString(),row.toString()).commit())
            throw new IOException("无法保存待确认任务");
    }

    private void restoreReviews() {
        SharedPreferences index = getSharedPreferences("review_index",0);
        for (Map.Entry<String,?> entry : index.getAll().entrySet()) {
            try {
                org.json.JSONObject row = new org.json.JSONObject((String)entry.getValue());
                Uri uri = Uri.parse(entry.getKey());
                AudioFolders.Item item = new AudioFolders.Item(uri,row.getString("name"),row.getString("relative"),row.optString("parent",null));
                LocalLibrary.Pending p = new LocalLibrary.Pending(row.getString("message"),row.getBoolean("retry"));
                p.draft = new java.io.File(getDir("review_drafts",0),row.getString("draft"));
                if (!p.draft.isFile()) throw new IOException();
                p.title=row.optString("title"); p.artist=row.optString("artist"); p.audit=row.optString("audit");
                reviews.put(uri,new Review(item,Uri.parse(row.getString("out")),Uri.parse(row.getString("archive")),
                        row.getString("fingerprint"),p,row.getBoolean("metadata"),row.getBoolean("lyrics")));
                returnedReviews.put(uri,row.getString("fingerprint"));
                reviewOffers.add(uri);
            } catch (Exception invalid) { index.edit().remove(entry.getKey()).apply(); }
        }
        updateReviewButtons();
    }

    private final class QueueButton extends Button {
        private final String label;
        private final int accent;

        QueueButton(String label, int accent, Runnable open) {
            super(MainActivity.this);
            this.label = label;
            this.accent = accent;
            configureButton(this, "", false, open);
            setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
            setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            setSingleLine(false);
            setMinWidth(0);
            setPaddingRelative(dp(9), dp(4), dp(6), dp(4));
            setCompoundDrawablePadding(dp(2));
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron, 0);
            setCompoundDrawableTintList(ColorStateList.valueOf(MUTED));
        }

        void bind(int total, boolean enabled) {
            setVisibility(total == 0 ? View.GONE : View.VISIBLE);
            setEnabled(enabled);
            setAlpha(enabled ? 1f : .6f);
            if (total == 0) return;
            String spoken = label + " · " + total + " 首";
            if (TextUtils.equals(getText(), spoken)) return;
            SpannableString caption = new SpannableString(spoken);
            int start = label.length() + " · ".length();
            caption.setSpan(new ForegroundColorSpan(accent), start, caption.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            setText(caption);
            setContentDescription(spoken);
        }
    }

    private void updateReviewButtons() {
        if (reviewButton == null || laterButton == null) return;
        Map<String, ?> records = laterPrefs().getAll();
        int pending = reviews.size();
        int later = records.size();
        boolean both = pending > 0 && later > 0;
        queueBar.setVisibility(pending + later == 0 ? View.GONE : View.VISIBLE);
        queueDivider.setVisibility(both ? View.VISIBLE : View.GONE);
        reviewButton.bind(pending, task == null);
        laterButton.bind(later, task == null);
        if (laterList != null) laterList.render(records);
    }

    private void showReviewDialog(AlertDialog dialog) {
        reviewDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (reviewDialog == dialog) {
                reviewDialog = null;
                repeatNoticeSongs = null;
            }
            if (activeCards != null && activeCards.dialog == dialog) activeCards = null;
            if (laterList != null && laterList.dialog == dialog) laterList = null;
        });
        dialog.show();
    }

    private void listReviews() {
        if (task != null || reviews.isEmpty()) return;
        showReviewCards(new ArrayList<>(reviews.keySet()));
    }

    private void showReviewCards(List<Uri> songs) {
        repeatNoticeSongs = null;
        songs.retainAll(reviews.keySet());
        reviewOffers.removeAll(songs);
        repeatedOffers.removeAll(songs);
        if (!songs.isEmpty()) {
            activeCards = new ReviewCards(songs);
            activeCards.show();
            refreshReviewSources();
        }
    }

    private void refreshReviewSources() {
        if (reviews.isEmpty()) return;
        Map<Uri, Review> snapshot = new HashMap<>(reviews);
        worker.execute(() -> {
            Map<Uri, String> parents = new HashMap<>();
            for (Review review : snapshot.values()) parents.put(review.item.uri, review.item.parentId);
            Set<Uri> missing = AudioFolders.missingDocuments(getContentResolver(), parents);
            if (!missing.isEmpty()) runOnUiThread(() -> discardMissingReviews(snapshot, missing));
        });
    }

    private void discardMissingReviews(Map<Uri, Review> snapshot, Set<Uri> missing) {
        if (isDestroyed()) return;
        Set<Uri> removed = new HashSet<>();
        String name = "";
        for (Uri uri : missing) {
            Review review = snapshot.get(uri);
            if (review == null || review != reviews.get(uri)) continue;
            clearReviewState(uri);
            removed.add(uri);
            name = review.item.name;
            if (tagEditor != null && tagEditor.sourceReview == review) tagEditor.showMissingSource();
        }
        if (removed.isEmpty()) return;
        files.removeIf(file -> removed.contains(file.uri));
        selected.removeAll(removed);
        renderFiles();
        if (activeCards != null && activeCards.dialog.isShowing()) activeCards.prune();
        if (repeatNoticeSongs != null && reviewDialog != null && reviewDialog.isShowing()) {
            repeatNoticeSongs.removeAll(removed);
            if (repeatNoticeSongs.isEmpty()) reviewDialog.dismiss();
            else reviewDialog.setMessage(repeatNoticeText(repeatNoticeSongs));
        }
        String subject = removed.size() == 1 ? "「" + name + "」的" : removed.size() + " 首音乐的";
        String message = subject + "原文件已删除或移走，已移出待确认";
        showStatus(message);
        if (resumed) toast(message);
    }

    private final class ReviewCards {
        final List<Uri> songs;
        int index;
        boolean detailsExpanded;
        final LinearLayout page = column();
        final FrameLayout deck = new FrameLayout(MainActivity.this);
        final LinearLayout card = column();
        final TextView position = text("", 13, MUTED), title = heading("", 21), artist = text("", 14, MUTED);
        final TextView gaps = heading("", 15), audit = text("", 13, MUTED);
        final Button disclosure;
        final ImageButton previous, next;
        final AlertDialog dialog;

        ReviewCards(List<Uri> songs) {
            this.songs = songs;
            int layers = Math.min(2, songs.size() - 1);
            for (int layer = layers; layer > 0; layer--) {
                View edge = new View(MainActivity.this);
                edge.setBackground(shape(layer == 1 ? TINT : PAPER, LINE));
                edge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                FrameLayout.LayoutParams paper = new FrameLayout.LayoutParams(-1, -1);
                paper.setMargins(dp(layer * 7), dp(layer * 6), dp(layer * 7), dp((layers - layer) * 6));
                deck.addView(edge, paper);
            }
            card.setPadding(dp(18), dp(4), dp(18), dp(16));
            card.setBackground(shape(Color.WHITE, LINE));
            FrameLayout.LayoutParams front = new FrameLayout.LayoutParams(-1, -2);
            front.bottomMargin = dp(layers * 6);
            deck.addView(card, front);
            LinearLayout nav = row();
            previous = arrow("上一首", -1);
            next = arrow("下一首", 1);
            position.setGravity(Gravity.CENTER);
            TextView section = heading("缺项待确认", 14);
            section.setTextColor(ACCENT);
            nav.addView(section, new LinearLayout.LayoutParams(0,-2,1));
            nav.addView(previous, new LinearLayout.LayoutParams(dp(48), dp(48)));
            nav.addView(position, new LinearLayout.LayoutParams(-2, dp(48)));
            nav.addView(next, new LinearLayout.LayoutParams(dp(48), dp(48)));
            ImageButton close = new ImageButton(MainActivity.this);
            close.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
            close.setImageTintList(ColorStateList.valueOf(MUTED));
            close.setContentDescription("返回");
            close.setTooltipText("返回");
            close.setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
            close.setOnClickListener(v -> leave());
            nav.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
            add(card, nav, 0);
            add(card, page, 0);
            LinearLayout track = row(), credits = column();
            ImageView note = new ImageView(MainActivity.this);
            note.setImageResource(R.drawable.ic_note);
            note.setBackground(shape(TINT, Color.TRANSPARENT));
            note.setPadding(dp(11), dp(11), dp(11), dp(11));
            note.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            track.addView(note, new LinearLayout.LayoutParams(dp(48), dp(48)));
            credits.setPadding(dp(12),0,0,0);
            add(credits, title, 0);
            add(credits, artist, 3);
            track.addView(credits, new LinearLayout.LayoutParams(0,-2,1));
            add(page, track, 6);
            divider(page, 16);
            LinearLayout missing = row();
            TextView label = text("待补项目", 13, MUTED);
            missing.addView(label);
            gaps.setTextColor(AMBER_INK);
            gaps.setPadding(dp(10), 0, 0, 0);
            missing.addView(gaps,new LinearLayout.LayoutParams(0,-2,1));
            add(page,missing,12);
            disclosure = quietButton("匹配详情", this::toggleDetails);
            disclosure.setTextSize(13);
            disclosure.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            disclosure.setPadding(0,0,0,0);
            disclosure.setTextColor(MUTED);
            disclosure.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_chevron, 0);
            add(page,disclosure,0);
            audit.setLineSpacing(dp(2),1);
            add(page,audit,0);
            Button edit = button("先编辑再入库", false, () -> decide(true));
            Button publish = button("先入库再编辑", true, () -> decide(false));
            if (getResources().getConfiguration().screenWidthDp < 330 || getResources().getConfiguration().fontScale > 1.3f) {
                add(page,edit,8);
                add(page,publish,6);
            } else add(page,paired(edit,publish),8);
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.addView(deck);
            dialog = new AlertDialog.Builder(MainActivity.this).setView(scroll).create();
            dialog.setOnCancelListener(d -> deferCards());
        }

        void show() {
            bind();
            showReviewDialog(dialog);
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            int width = getResources().getDisplayMetrics().widthPixels;
            dialog.getWindow().setLayout(Math.min(dp(460), width - dp(32)), -2);
        }

        private ImageButton arrow(String label, int step) {
            ImageButton arrow = new ImageButton(MainActivity.this);
            arrow.setImageResource(R.drawable.ic_chevron);
            arrow.setRotation(step < 0 ? 180 : 0);
            arrow.setContentDescription(label);
            arrow.setTooltipText(label);
            arrow.setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
            arrow.setOnClickListener(v -> turnPage(step));
            return arrow;
        }

        private void turnPage(int step) {
            int target = index + step;
            if (target < 0 || target >= songs.size()) return;
            page.animate().cancel();
            index = target;
            bind();
            boolean animate = android.animation.ValueAnimator.areAnimatorsEnabled();
            page.setTranslationX(animate ? step * dp(38) : 0f);
            page.setAlpha(animate ? .45f : 1f);
            if (animate) page.animate().translationX(0f).alpha(1f).setDuration(190)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }

        private void prune() {
            if (songs.isEmpty()) return;
            Uri current = songs.get(index);
            if (!songs.retainAll(reviews.keySet())) return;
            if (songs.isEmpty()) { dialog.dismiss(); return; }
            int layers = Math.min(2, songs.size() - 1);
            while (deck.getChildCount() > layers + 1) deck.removeViewAt(0);
            for (int i = 0; i < layers; i++) {
                View edge = deck.getChildAt(i);
                FrameLayout.LayoutParams sheet = (FrameLayout.LayoutParams)edge.getLayoutParams();
                sheet.bottomMargin = dp(i * 6);
                edge.setLayoutParams(sheet);
            }
            FrameLayout.LayoutParams front = (FrameLayout.LayoutParams)card.getLayoutParams();
            front.bottomMargin = dp(layers * 6);
            card.setLayoutParams(front);
            int kept = songs.indexOf(current);
            index = kept < 0 ? Math.min(index, songs.size() - 1) : kept;
            bind();
        }

        private void bind() {
            Review current = reviews.get(songs.get(index));
            if (current == null) { dialog.dismiss(); return; }
            int total = songs.size();
            position.setVisibility(total == 1 ? View.GONE : View.VISIBLE);
            position.setText((index + 1) + " / " + total);
            for (ImageButton arrow : new ImageButton[]{previous, next}) arrow.setVisibility(total == 1 ? View.GONE : View.VISIBLE);
            previous.setEnabled(index > 0);
            next.setEnabled(index + 1 < total);
            previous.setAlpha(previous.isEnabled() ? 1f : .3f);
            next.setAlpha(next.isEnabled() ? 1f : .3f);
            String name = current.item.name;
            int dot = name.lastIndexOf('.');
            title.setText(current.pending.title.isEmpty() ? (dot > 0 ? name.substring(0, dot) : name) : current.pending.title);
            title.setTextSize(18);
            String format = current.item.extension.toUpperCase(java.util.Locale.ROOT);
            artist.setText(current.pending.artist.isEmpty() ? format : current.pending.artist + "  ·  " + format);
            gaps.setText(current.pending.getMessage());
            String notes = current.pending.audit;
            audit.setText(current.item.relativeName + (notes.isEmpty() ? "" : "\n" + notes.replace(" · ", "\n")));
            renderDetails();
        }

        private void toggleDetails() {
            detailsExpanded = !detailsExpanded;
            renderDetails();
        }

        private void renderDetails() {
            audit.setVisibility(detailsExpanded ? View.VISIBLE : View.GONE);
            disclosure.setText(detailsExpanded ? "收起详情" : "匹配详情");
        }

        private void deferCards() {
            for (Uri uri : songs) {
                Review review = reviews.get(uri);
                if (review != null) returnedReviews.put(uri, review.fingerprint);
            }
        }

        private void leave() { deferCards(); dialog.dismiss(); }

        private void decide(boolean edit) {
            Review current = reviews.get(songs.get(index));
            dialog.dismiss();
            if (current == null) return;
            List<Uri> remaining = new ArrayList<>(songs.subList(index + 1, songs.size()));
            remaining.addAll(songs.subList(0, index));
            openReview(current, edit, remaining);
        }
    }

    private void openReview(Review review, boolean edit, List<Uri> remaining) {
        if (!reviewTargetsCurrent(review)) return;
        returnedReviews.put(review.item.uri, review.fingerprint);
        workOnReview("正在读取已匹配的资料", review, remaining, () -> {
            if (!review.fingerprint.equals(AudioFolders.fingerprint(getContentResolver(), review.item))) {
                runOnUiThread(() -> removeReview(review.item.uri));
                throw new IOException("原文件已变更，请重新扫描补全");
            }
            TagEdit.Snapshot original = LocalLibrary.readTags(this, review.item);
            TagEdit auto = ReviewDraft.load(review.pending.draft, original);
            auto.sourceDigest = original.sourceDigest;
            original.values.putAll(auto.values);
            if (auto.replacementCover != null) original.cover = auto.replacementCover;
            return () -> {
                if (!edit) { finishReview(review, auto, remaining); return; }
                tagEditor = new TagEditor(java.util.Collections.singletonList(review.item), original, "补全后入库",
                        "待补：" + review.pending.getMessage(), changes -> {
                    auto.values.putAll(changes.values);
                    auto.manual.addAll(changes.manual);
                    if (changes.clearCover || changes.replacementCover != null) {
                        auto.clearCover = changes.clearCover;
                        auto.replacementCover = changes.replacementCover;
                    }
                    finishReview(review, auto, remaining);
                });
                tagEditor.sourceReview = review;
            };
        });
    }

    private void finishReview(Review review, TagEdit edits, List<Uri> remaining) {
        if (!reviewTargetsCurrent(review)) return;
        workOnReview("正在入库 · " + review.item.name, review, remaining, () -> {
            BatchResults batch = new BatchResults();
            publishAudio(review.item, review.output, review.archive, review.lyrics, review.metadata,
                    false, false, batch, review, edits);
            return () -> {
                for (Uri uri : remaining) if (reviews.containsKey(uri)) reviewOffers.add(uri);
                showStatus(batch.summary(false));
                scan(batch.summary(false));
            };
        });
    }

    private boolean reviewTargetsCurrent(Review review) {
        if (AudioFolders.same(review.output, saveDir) && AudioFolders.same(review.archive, archiveDir)) return true;
        new AlertDialog.Builder(this).setTitle("此任务的目录已切换")
                .setMessage("完美音乐存放目录\n" + path(review.output) + "\n\n原始音乐存放目录\n" + path(review.archive)
                        + "\n\n可切回以上目录继续处理，或在当前目录重新扫描补全。")
                .setPositiveButton("知道了",null).show();
        return false;
    }

    private void workOnReview(String progress, Review review, List<Uri> remaining, Work action) {
        work(progress, () -> {
            try {
                return action.run();
            } catch (Exception failure) {
                checkCancelled();
                Uri uri = review.item.uri;
                if (!reviewSourceMissing(review.item)) {
                    if (failure instanceof IllegalArgumentException || failure instanceof java.io.FileNotFoundException)
                        throw new IOException("暂时无法读取文件，请确认目录可访问后重试", failure);
                    throw failure;
                }
                return () -> {
                    discardMissingReviews(java.util.Collections.singletonMap(uri, review), java.util.Collections.singleton(uri));
                    for (Uri song : remaining) if (reviews.containsKey(song)) reviewOffers.add(song);
                };
            }
        });
    }

    private boolean reviewSourceMissing(AudioFolders.Item file) {
        return AudioFolders.missingDocuments(getContentResolver(),
                java.util.Collections.singletonMap(file.uri, file.parentId)).contains(file.uri);
    }

    private void rememberMissing(Uri uri, String parentId, boolean metadata, boolean lyrics) throws Exception {
        AudioFolders.Item file = AudioFolders.fromUri(getContentResolver(), uri, parentId);
        org.json.JSONObject previous = new org.json.JSONObject(laterPrefs().getString(uri.toString(), "{}"));
        boolean extended = previous.optBoolean("extended"), instrumental = previous.optBoolean("instrumental");
        List<String> gaps = LocalLibrary.savedGaps(this, file, metadata, lyrics, extended, instrumental);
        if (previous.optBoolean("sidecar") && !AudioFolders.lyricsExists(getContentResolver(), uri, parentId, file.name))
            gaps.add("同名 LRC");
        storeGaps(uri, parentId, file.name, metadata, lyrics, gaps, extended, instrumental);
    }

    private void storeGaps(Uri uri, String parentId, String name, boolean metadata, boolean lyrics,
                           List<String> gaps, boolean extended, boolean instrumental) throws org.json.JSONException {
        SharedPreferences.Editor editor = laterPrefs().edit();
        if (gaps.isEmpty()) editor.remove(uri.toString());
        else editor.putString(uri.toString(), new org.json.JSONObject().put("name", name)
                .put("gaps", String.join("、", gaps)).put("parent", parentId).put("metadata", metadata).put("lyrics", lyrics)
                .put("extended", extended).put("instrumental", instrumental).put("sidecar", gaps.contains("同名 LRC")).toString());
        editor.apply();
    }

    private void listLater() {
        if (task != null || laterList != null) return;
        laterList = new LaterList();
        laterList.show();
        refreshLaterRecords();
    }

    private SharedPreferences laterPrefs() {
        return getSharedPreferences("later_edits", MODE_PRIVATE);
    }

    private void refreshLaterRecords() {
        if (laterPrefs().getAll().isEmpty()) { updateReviewButtons(); return; }
        worker.execute(() -> {
            SharedPreferences prefs = laterPrefs();
            Set<String> missing = LaterEdits.missing(getContentResolver(), prefs.getAll());
            if (!missing.isEmpty()) {
                SharedPreferences.Editor changes = prefs.edit();
                for (String key : missing) changes.remove(key);
                changes.apply();
            }
            runOnUiThread(() -> { if (!isDestroyed()) updateReviewButtons(); });
        });
    }

    private final class LaterList extends android.widget.BaseAdapter {
        final Set<String> checked = new HashSet<>();
        final android.widget.ListView list = new android.widget.ListView(MainActivity.this);
        final TextView notice = text("", 14, MUTED);
        final AlertDialog dialog;
        List<LaterEdits.Entry> entries = new ArrayList<>();
        Map<String, ?> displayed;
        boolean busy;

        LaterList() {
            LinearLayout body = dialogForm();
            notice.setVisibility(View.GONE);
            add(body, notice, 6);
            list.setAdapter(this);
            add(body, list, 4);
            dialog = new AlertDialog.Builder(MainActivity.this).setTitle("已入库待编辑")
                    .setView(body).setNeutralButton("删除记录", null).setNegativeButton("返回", null).create();
        }

        void show() {
            showReviewDialog(dialog);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                int count = checked.size();
                SharedPreferences.Editor changes = laterPrefs().edit();
                for (String key : checked) changes.remove(key);
                changes.apply();
                checked.clear();
                message("已删除 " + count + " 条记录，音乐文件已保留");
                updateReviewButtons();
            });
            render(laterPrefs().getAll());
        }

        void render(Map<String, ?> records) {
            if (!dialog.isShowing()) return;
            boolean changed = !records.equals(displayed);
            if (changed) {
                displayed = records;
                entries = LaterEdits.entries(records);
                checked.retainAll(records.keySet());
                dialog.setTitle("已入库待编辑 · " + entries.size() + " 首");
            }
            boolean working = task != null;
            if (changed || busy != working) {
                busy = working;
                notifyDataSetChanged();
            }
            if (entries.isEmpty() && notice.length() == 0) message("暂无待编辑记录");
            updateDelete();
        }

        void message(String value) {
            notice.setText(value);
            notice.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void updateDelete() {
            Button delete = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            delete.setEnabled(!busy && !checked.isEmpty());
            delete.setText(checked.isEmpty() ? "删除记录" : "删除记录 (" + checked.size() + ")");
        }

        @Override public int getCount() { return entries.size(); }
        @Override public LaterEdits.Entry getItem(int index) { return entries.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public View getView(int index, View recycled, android.view.ViewGroup parent) {
            LaterRow row = recycled == null ? new LaterRow() : (LaterRow) recycled;
            row.bind(getItem(index));
            return row;
        }

        private final class LaterRow extends LinearLayout {
            LaterEdits.Entry entry;
            final CheckBox select = new CheckBox(MainActivity.this);
            final TextView folder = text("", 13, MUTED), gaps = text("", 13, MUTED);
            final Button edit = quietButton("编辑标签", () -> edit(entry));

            LaterRow() {
                super(MainActivity.this);
                setOrientation(VERTICAL);
                LinearLayout top = row();
                select.setTextSize(15);
                select.setTextColor(INK);
                select.setMinHeight(dp(48));
                select.setButtonTintList(controlColors());
                top.addView(select, new LayoutParams(0, -2, 1));
                top.addView(edit, new LayoutParams(-2, -2));
                add(this, top, 2);
                folder.setPaddingRelative(dp(6),0,dp(6),0);
                gaps.setTextColor(AMBER_INK);
                gaps.setPaddingRelative(dp(6),0,dp(6),0);
                add(this, folder, 0);
                add(this, gaps, 2);
                setPadding(0, 0, 0, dp(8));
            }

            void bind(LaterEdits.Entry value) {
                entry = value;
                String key = value.uri.toString();
                select.setOnCheckedChangeListener(null);
                select.setText(value.name);
                select.setChecked(checked.contains(key));
                select.setEnabled(!busy);
                select.setOnCheckedChangeListener((v, on) -> {
                    if (on) checked.add(key); else checked.remove(key);
                    updateDelete();
                });
                folder.setText("文件夹  " + value.folder);
                gaps.setText(value.gaps.isEmpty() ? "" : "待补  " + value.gaps);
                gaps.setVisibility(value.gaps.isEmpty() ? View.GONE : View.VISIBLE);
                edit.setContentDescription("编辑标签 " + value.name);
                edit.setEnabled(!busy);
            }
        }

        void edit(LaterEdits.Entry entry) {
            if (task != null || entry == null) return;
            message("");
            Uri uri = entry.uri;
            work("正在读取入库歌曲", () -> {
                try {
                    AudioFolders.Item item = AudioFolders.fromUri(getContentResolver(), uri, entry.parentId);
                    TagEdit.Snapshot snapshot = LocalLibrary.readTags(MainActivity.this, item);
                    return () -> {
                        showStatus("");
                        if (dialog.isShowing()) tagEditor = new TagEditor(java.util.Collections.singletonList(item), snapshot,
                                "创建新副本", entry.folder + "\n待补  " + entry.gaps, null);
                    };
                } catch (Exception failure) {
                    checkCancelled();
                    String problem = reason(failure);
                    boolean missing = false;
                    try { missing = AudioFolders.missingOutputCopy(getContentResolver(), uri, entry.parentId); }
                    catch (IOException | RuntimeException lookupFailed) { problem = reason(lookupFailed); }
                    if (missing) laterPrefs().edit().remove(uri.toString()).apply();
                    String result = missing ? "该文件已被删除" : problem;
                    return () -> { message(result); showStatus(result); toast(result); updateReviewButtons(); };
                }
            });
        }
    }

    private void maybeOfferReview() {
        if (!resumed || reviewOffers.isEmpty() || task != null || tagEditor != null || reviewDialog != null || isFinishing()) return;
        List<Uri> songs = new ArrayList<>(reviewOffers);
        if (repeatedOffers.containsAll(songs)) {
            reviewOffers.removeAll(songs);
            repeatedOffers.removeAll(songs);
            repeatNoticeSongs = songs;
            showReviewDialog(new AlertDialog.Builder(this).setTitle("歌曲仍有缺项")
                    .setMessage(repeatNoticeText(songs))
                    .setNegativeButton("返回", null)
                    .setPositiveButton("查看待确认", (d, w) -> showReviewCards(songs)).create());
        } else {
            showReviewCards(songs);
        }
    }

    private String repeatNoticeText(List<Uri> songs) {
        String subject = songs.size() == 1 ? "「" + reviews.get(songs.get(0)).item.name + "」" : "这 " + songs.size() + " 首歌";
        return subject + "的缺项与上次相同，仍待确认。";
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        refreshReviewSources();
        refreshLaterRecords();
        maybeOfferReview();
    }

    @Override protected void onPause() { resumed = false; super.onPause(); }

    private void openTagEditor(List<AudioFolders.Item> items) {
        if (task != null || items.isEmpty()) return;
        if (items.size() == 1) {
            work("正在读取标签", () -> readTagEditor(items, null));
        } else {
            tagEditor = new TagEditor(items, null);
        }
    }

    private final class LibraryBrowser {
        final Uri directory;
        final TextView notice = text("", 14, MUTED);
        final android.widget.ListView list = new android.widget.ListView(MainActivity.this);
        final ArrayAdapter<AudioFolders.Item> songs = new ArrayAdapter<AudioFolders.Item>(
                MainActivity.this, android.R.layout.simple_list_item_1) {
            @Override public View getView(int index, View recycled, android.view.ViewGroup parent) {
                TextView label = (TextView) super.getView(index, recycled, parent);
                label.setText(getItem(index).relativeName);
                label.setTextSize(15);
                label.setSingleLine(false);
                label.setMaxLines(3);
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setPaddingRelative(0, dp(8), 0, dp(8));
                return label;
            }
        };
        final AlertDialog dialog;

        LibraryBrowser(Uri directory) {
            this.directory = directory;
            LinearLayout body = dialogForm();
            TextView location = text(AudioFolders.label(directory),13,MUTED);
            location.setTextIsSelectable(true);
            add(body,location,4);
            add(body, notice, 6);
            list.setAdapter(songs);
            list.setOnItemClickListener((parent, view, index, id) -> edit(songs.getItem(index)));
            add(body, list, 4);
            dialog = new AlertDialog.Builder(MainActivity.this).setTitle("库内音乐")
                    .setView(body).setNeutralButton("核对库内资料", null).setNegativeButton("返回", null).create();
        }

        void show() {
            showReviewDialog(dialog);
            Button audit = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            audit.setEnabled(false);
            audit.setOnClickListener(v -> auditTags(audit));
            message("正在读取音乐目录…");
            work(null, () -> {
                try {
                    List<AudioFolders.Item> found = AudioFolders.scan(getContentResolver(), directory);
                    return () -> {
                        if (!dialog.isShowing()) return;
                        songs.addAll(found);
                        audit.setEnabled(!found.isEmpty());
                        updateTitle();
                        message(found.isEmpty() ? "此目录暂无音乐" : "");
                    };
                } catch (Exception error) {
                    return () -> message("无法读取音乐目录。" + reason(error));
                }
            });
        }

        void message(String value) {
            notice.setText(value);
            notice.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void updateTitle() { dialog.setTitle("库内音乐 · " + songs.getCount() + " 首"); }

        void auditTags(Button audit) {
            if (task != null) return;
            List<AudioFolders.Item> items = new ArrayList<>();
            for (int i = 0; i < songs.getCount(); i++) items.add(songs.getItem(i));
            boolean checkLyrics = lyrics.isChecked(), checkMetadata = metadata.isChecked();
            if (!checkLyrics && !checkMetadata) { message("请先勾选歌曲资料或歌词"); return; }
            message("正在核对库内标签…");
            audit.setEnabled(false);
            work(null, () -> {
                int incomplete = 0, failures = 0;
                for (AudioFolders.Item item : items) {
                    checkCancelled();
                    try {
                        String key = item.uri.toString();
                        org.json.JSONObject old = new org.json.JSONObject(laterPrefs().getString(key, "{}"));
                        boolean instrumental = old.optBoolean("instrumental");
                        boolean meta = checkMetadata || old.optBoolean("metadata");
                        boolean lyric = checkLyrics || old.optBoolean("lyrics");
                        List<String> gaps = LocalLibrary.savedGaps(MainActivity.this, item, meta, lyric, true, instrumental);
                        if (old.optBoolean("sidecar") && !AudioFolders.lyricsExists(getContentResolver(), item.uri, item.parentId, item.name))
                            gaps.add("同名 LRC");
                        storeGaps(item.uri, item.parentId, item.name, meta, lyric, gaps, true, instrumental);
                        if (!gaps.isEmpty()) incomplete++;
                    } catch (Exception error) { checkCancelled(); failures++; }
                }
                String summary = "已核对 " + (items.size() - failures) + " 首 · 已入库待编辑 " + incomplete + " 首"
                        + (failures == 0 ? "" : " · 读取失败 " + failures + " 首");
                return () -> { audit.setEnabled(true); message(summary); showStatus(summary); updateReviewButtons(); };
            });
        }

        void edit(AudioFolders.Item song) {
            if (task != null) return;
            message("正在读取标签…");
            work(null, () -> {
                try {
                    String version = AudioFolders.fingerprint(getContentResolver(), song);
                    TagEdit.Snapshot snapshot = LocalLibrary.readTags(MainActivity.this, song);
                    return () -> {
                        if (!dialog.isShowing()) return;
                        message("");
                        tagEditor = new TagEditor(java.util.Collections.singletonList(song), snapshot, "覆盖原文件",
                                AudioFolders.label(directory) + "/" + song.relativeName, edits -> save(song, version, edits));
                    };
                } catch (Exception error) {
                    return fileError(song, error);
                }
            });
        }

        void save(AudioFolders.Item song, String version, TagEdit edits) {
            if (edits.isEmpty()) { message("标签未改动"); return; }
            message("正在保存标签…");
            work(null, () -> {
                try {
                    if (!version.equals(AudioFolders.fingerprint(getContentResolver(), song)))
                        return () -> message("文件已发生变化，请重新打开后编辑");
                    LocalLibrary.Saved saved = LocalLibrary.saveTags(MainActivity.this, song, directory, edits, true);
                    String later = laterPrefs().getString(song.uri.toString(), null);
                    if (later != null) {
                        try {
                            org.json.JSONObject options = new org.json.JSONObject(later);
                            rememberMissing(song.uri, song.parentId, options.optBoolean("metadata"), options.optBoolean("lyrics"));
                        } catch (Exception error) {
                            return () -> message(song.name + " · 标签已保存，待编辑记录暂未更新");
                        }
                    }
                    return () -> message(song.name + " · " + saved.detail);
                } catch (Exception error) {
                    return fileError(song, error);
                }
            });
        }

        Runnable fileError(AudioFolders.Item song, Exception error) {
            if (reviewSourceMissing(song)) {
                return () -> {
                    songs.remove(song);
                    updateTitle();
                    message(song.name + " 已删除或移走");
                };
            }
            return () -> message(song.name + " · " + reason(error));
        }
    }

    private void openOutputTagEditor(LocalLibrary.Saved saved, LinearLayout entry) {
        Uri output = saved.uri;
        work("正在读取标签", () -> {
            try {
                AudioFolders.Item item = AudioFolders.fromUri(getContentResolver(), output, saved.parentId);
                return readTagEditor(java.util.Collections.singletonList(item), entry);
            } catch (IOException | SecurityException | IllegalArgumentException error) {
                checkCancelled();
                // ExternalStorageProvider also throws IllegalArgumentException for a deleted tree child.
                if (!AudioFolders.missingOutputCopy(getContentResolver(), output, saved.parentId)) {
                    if (error instanceof IllegalArgumentException)
                        throw new IOException("暂时无法读取此副本，请确认歌曲库可访问后重试", error);
                    throw error;
                }
                return () -> discardOutputRecord(entry);
            }
        });
    }

    private void discardOutputRecord(LinearLayout entry) {
        results.removeView(entry);
        if (results.getChildCount() == 0) resultHeader.setVisibility(View.GONE);
        String message = "库中暂无此副本或该副本已删除";
        showStatus(message);
        toast(message);
    }

    private Runnable readTagEditor(List<AudioFolders.Item> items, LinearLayout outputEntry) throws Exception {
        TagEdit.Snapshot snapshot = LocalLibrary.readTags(this, items.get(0));
        return () -> {
            showStatus("");
            tagEditor = new TagEditor(items, snapshot);
            tagEditor.outputEntry = outputEntry;
        };
    }

    private void saveTags(List<AudioFolders.Item> items, TagEdit edits, boolean inPlace, LinearLayout outputEntry) {
        Uri output = saveDir;
        if (outputEntry == null) clearOutputRecords();
        work("正在保存标签", () -> {
            BatchResults batch = new BatchResults();
            for (AudioFolders.Item item : items) {
                checkCancelled();
                try {
                    LocalLibrary.Saved saved = LocalLibrary.saveTags(this, item, output, edits, inPlace);
                    batch.add(report(saved, inPlace ? outputEntry : null));
                    if (inPlace) {
                        getSharedPreferences("archive_pending", MODE_PRIVATE).edit().remove(item.uri.toString()).apply();
                        runOnUiThread(() -> removeReview(item.uri));
                        String later = getSharedPreferences("later_edits", MODE_PRIVATE).getString(item.uri.toString(), null);
                        if (later != null) {
                            org.json.JSONObject options = new org.json.JSONObject(later);
                            rememberMissing(item.uri, item.parentId, options.optBoolean("metadata"), options.optBoolean("lyrics"));
                        }
                    }
                } catch (Exception error) {
                    checkCancelled();
                    if (outputEntry != null && AudioFolders.missingOutputCopy(getContentResolver(), item.uri, item.parentId))
                        return () -> discardOutputRecord(outputEntry);
                    reportError(item.name, error);
                    batch.failed++;
                }
            }
            return () -> showStatus(batch.summary(false));
        });
    }

    private final class TagEditor {
        Review sourceReview;
        LinearLayout outputEntry;
        final TextView sourceNotice;
        final EnumMap<TagEdit.Field, EditText> inputs = new EnumMap<>(TagEdit.Field.class);
        final EnumMap<TagEdit.Field, Spinner> modes = new EnumMap<>(TagEdit.Field.class);
        final ImageView preview = new ImageView(MainActivity.this);
        final TextView coverStatus = text("", 14, MUTED);
        final TagEdit.Snapshot snapshot;
        final byte[] existingCover;
        final AlertDialog dialog;
        final Uri previewUri;
        final String songName;
        LyricsCalibration calibration;
        byte[] newCover;
        boolean clearCover;

        TagEditor(List<AudioFolders.Item> items, TagEdit.Snapshot snapshot) {
            this(items, snapshot, "添加为新副本", saveDir == null ? "新副本需选择完美音乐存放目录" : "新副本保存到 " + AudioFolders.label(saveDir), null);
        }

        TagEditor(List<AudioFolders.Item> items, TagEdit.Snapshot snapshot, String saveLabel, String subtitle, EditorSave action) {
            this.snapshot = snapshot;
            previewUri = snapshot == null ? null : items.get(0).uri;
            songName = snapshot == null ? items.size() + " 首歌曲" : items.get(0).name;
            existingCover = snapshot == null ? null : snapshot.cover;
            ScrollView scroll = new ScrollView(MainActivity.this);
            LinearLayout form = column();
            form.setPadding(dp(20), dp(8), dp(20), dp(12));
            scroll.addView(form);
            sourceNotice = text(subtitle, 13, MUTED);
            add(form, sourceNotice, 5);
            LinearLayout shortcuts = row();
            add(form, shortcuts, 4);
            TextView basics = heading("歌曲资料",15);
            add(form,basics,8);
            for (TagEdit.Field field : TagEdit.Field.values()) {
                if (field != TagEdit.Field.LYRICS) addField(form, field);
            }
            divider(form,12);
            addField(form,TagEdit.Field.LYRICS);
            View lyricLabel = (View)inputs.get(TagEdit.Field.LYRICS).getParent();
            divider(form,14);
            TextView coverLabel = heading("封面",15);
            add(form,coverLabel,10);
            View[] anchors = {basics, lyricLabel, coverLabel};
            String[] labels = {"歌曲资料","歌词","封面"};
            shortcuts.setBackground(shape(PAPER,Color.TRANSPARENT));
            for (int i=0; i<anchors.length; i++) {
                View anchor = anchors[i];
                Button jump = quietButton(labels[i],() -> scroll.smoothScrollTo(0,Math.max(0,anchor.getTop()-dp(24))));
                jump.setContentDescription("定位到" + labels[i]);
                shortcuts.addView(jump,new LinearLayout.LayoutParams(0,-2,1));
            }
            if (items.size() == 1 && snapshot != null) {
                add(form, quietButton("复制歌曲资料", this::copySongMetadata), 2);
            }
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview.setBackground(shape(TINT, LINE));
            form.addView(preview, new LinearLayout.LayoutParams(dp(96), dp(96)));
            add(form, coverStatus, 5);
            LinearLayout coverActions = row();
            Button choose = button("选择图片", false, () -> {
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                        .addCategory(Intent.CATEGORY_OPENABLE);
                picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/jpeg", "image/png"});
                launchPicker(picker, PICK_COVER);
            });
            Button clear = button("移除封面", false, () -> {
                newCover = null;
                clearCover = true;
                renderCover();
            });
            Button keep = button("保留封面", false, () -> {
                newCover = null;
                clearCover = false;
                renderCover();
            });
            for (Button coverAction : new Button[]{choose, clear, keep}) {
                coverActions.addView(coverAction, new LinearLayout.LayoutParams(0, -2, 1));
            }
            add(form, coverActions, 5);
            renderCover();
            String title = snapshot == null ? "批量编辑标签" : "编辑单首标签";
            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this)
                    .setCustomTitle(MusicPanel.header(MainActivity.this,title,songName)).setView(scroll)
                    .setNegativeButton("返回", null).setPositiveButton(saveLabel, null);
            if (action == null) builder.setNeutralButton("覆盖原副本", null);
            dialog = builder.create();
            dialog.setOnDismissListener(ignored -> {
                if (tagEditor == this) tagEditor = null;
            });
            form.setFocusableInTouchMode(true);
            form.requestFocus();
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(action != null || saveDir != null);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> submit(items, action, false));
            if (action == null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> submit(items, null, true));
        }

        private void copySongMetadata() {
            StringBuilder info = new StringBuilder("歌曲资料（不含歌词和封面）\n文件名：").append(songName).append('\n');
            TagEdit.Field[] fields = {
                    TagEdit.Field.TITLE, TagEdit.Field.ARTIST, TagEdit.Field.ALBUM,
                    TagEdit.Field.ALBUM_ARTIST, TagEdit.Field.YEAR, TagEdit.Field.TRACK,
                    TagEdit.Field.DISC, TagEdit.Field.GENRE, TagEdit.Field.COMPOSER,
                    TagEdit.Field.LYRICIST, TagEdit.Field.COMMENT
            };
            for (TagEdit.Field field : fields) {
                EditText input = inputs.get(field);
                String value = input == null ? "" : input.getText().toString().trim();
                info.append(field.label).append("：").append(value.isEmpty() ? "（未填写）" : value).append('\n');
            }
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard == null) { toast("无法访问剪贴板"); return; }
            clipboard.setPrimaryClip(ClipData.newPlainText("歌曲资料", info.toString().trim()));
            toast("歌曲资料已复制，不含歌词和封面");
        }

        private void submit(List<AudioFolders.Item> items, EditorSave action, boolean inPlace) {
            if (outputEntry != null) {
                AudioFolders.Item source = items.get(0);
                work(null, () -> {
                    try {
                        AudioFolders.fromUri(getContentResolver(), source.uri, source.parentId);
                    } catch (IOException | RuntimeException failure) {
                        checkCancelled();
                        try {
                            if (AudioFolders.missingOutputCopy(getContentResolver(), source.uri, source.parentId)) {
                                return () -> {
                                    if (!dialog.isShowing()) return;
                                    dialog.dismiss();
                                    discardOutputRecord(outputEntry);
                                };
                            }
                        } catch (IOException | RuntimeException unavailable) {
                            // A failed directory listing cannot confirm deletion.
                        }
                        return () -> {
                            if (!dialog.isShowing()) return;
                            String message = "暂时无法读取此副本，请确认歌曲库可访问后重试";
                            sourceNotice.setText(message);
                            toast(message);
                        };
                    }
                    return () -> {
                        if (dialog.isShowing()) submitVerified(items, action, inPlace);
                    };
                });
                return;
            }
            submitVerified(items, action, inPlace);
        }

        private void submitVerified(List<AudioFolders.Item> items, EditorSave action, boolean inPlace) {
            TagEdit edits = collect();
            if (edits == null) return;
            if (edits.isEmpty() && action == null) {
                toast("请选择要修改的标签");
                return;
            }
            ScrollView scroll = new ScrollView(MainActivity.this);
            LinearLayout changes = MusicPanel.column(MainActivity.this,20,0);
            scroll.addView(changes);
            for (Map.Entry<TagEdit.Field,String> field : edits.values.entrySet()) {
                String old = snapshot == null ? "每首原值" : snapshot.values.get(field.getKey());
                addChange(changes,field.getKey().label,previewValue(old),previewValue(field.getValue()));
            }
            if (edits.clearCover || edits.replacementCover != null)
                addChange(changes,"封面",snapshot == null ? "每首原值" : existingCover == null ? "空" : "已有图片",
                        edits.clearCover ? "移除" : "新图片");
            if (changes.getChildCount() == 0) add(changes,text("按当前标签保存。",15,MUTED),6);
            MusicPanel.style(new AlertDialog.Builder(MainActivity.this).setCustomTitle(MusicPanel.header(MainActivity.this,
                    items.size() == 1 ? "标签修改预览" : "批量修改预览",songName)).setView(scroll)
                    .setNegativeButton("返回编辑",null).setPositiveButton("确认保存",(d,w) -> {
                        dialog.dismiss();
                        if (action == null) saveTags(items, edits, inPlace, outputEntry);
                        else action.accept(edits);
                    }).show());
        }

        private void addChange(LinearLayout changes,String label,String oldValue,String newValue) {
            MusicPanel.divider(changes);
            add(changes,heading(label,14),10);
            LinearLayout before = MusicPanel.line(MainActivity.this,"修改前",oldValue,MUTED);
            before.setPadding(dp(8),dp(6),dp(8),dp(6));
            add(changes,before,4);
            LinearLayout next = MusicPanel.line(MainActivity.this,"修改后",newValue,ACCENT);
            MusicPanel.surface(next,TINT);
            next.setPadding(dp(8),dp(6),dp(8),dp(6));
            add(changes,next,3);
        }

        private String previewValue(String value) {
            return value == null || value.isEmpty() ? "（空）" : value;
        }

        void showMissingSource() {
            sourceNotice.setText("原文件已删除或移走，无法入库。可复制已填内容后返回。");
            sourceNotice.setTextColor(AMBER_INK);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        }

        private void addField(LinearLayout form, TagEdit.Field field) {
            add(form, heading(field.label, 14), 10);
            boolean multiline = field == TagEdit.Field.LYRICS || field == TagEdit.Field.COMMENT;
            LinearLayout line = row();
            EditText input = new EditText(MainActivity.this);
            input.setTextSize(14);
            input.setTextColor(INK);
            input.setHintTextColor(MUTED);
            input.setMinHeight(dp(48));
            input.setPadding(dp(12), dp(10), dp(12), dp(10));
            android.graphics.drawable.StateListDrawable inputBackground = new android.graphics.drawable.StateListDrawable();
            inputBackground.addState(new int[]{android.R.attr.state_focused}, shape(Color.WHITE, ACCENT));
            inputBackground.addState(new int[0], shape(PAPER, LINE));
            input.setBackground(inputBackground);
            input.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
            input.setMaxLines(multiline ? 6 : 1);
            if (multiline) input.setMinLines(2);
            input.setContentDescription(field.label);
            inputs.put(field, input);
            line.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
            add(form, line, 0);
            if (snapshot != null) {
                input.setText(snapshot.values.get(field));
                input.setHint("未填写");
                if (field == TagEdit.Field.LYRICS) addLyricsClipboard(form, input);
                return;
            }

            TextView unchanged = text("保留每首原值", 14, MUTED);
            line.addView(unchanged, 0, new LinearLayout.LayoutParams(0, -2, 1));
            input.setVisibility(View.GONE);
            input.setHint("填写统一值");
            Spinner mode = new Spinner(MainActivity.this);
            ArrayAdapter<String> choices = new ArrayAdapter<>(MainActivity.this,
                    android.R.layout.simple_spinner_item, new String[]{"保留", "填写", "清空"});
            choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            mode.setAdapter(choices);
            mode.setContentDescription(field.label + "操作");
            mode.setMinimumHeight(dp(48));
            line.addView(mode, new LinearLayout.LayoutParams(dp(89), -2));
            mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    boolean filling = position == 1;
                    input.setVisibility(filling ? View.VISIBLE : View.GONE);
                    unchanged.setVisibility(filling ? View.GONE : View.VISIBLE);
                    unchanged.setText(position == 2 ? "清空每首的这一项" : "保留每首原值");
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            modes.put(field, mode);
            if (field == TagEdit.Field.LYRICS) addLyricsClipboard(form, input);
        }

        private void addLyricsClipboard(LinearLayout form, EditText input) {
            Button copy = quietButton("复制歌词", () -> {
                String value = input.getText().toString();
                if (value.isEmpty()) { toast("没有可复制的歌词"); return; }
                ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                if (clipboard == null) return;
                clipboard.setPrimaryClip(ClipData.newPlainText("歌词", value));
                toast("歌词已复制");
            });
            Button paste = quietButton("粘贴替换", () -> {
                ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
                CharSequence value = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
                if (value == null || value.toString().trim().isEmpty()) { toast("剪贴板没有歌词文本"); return; }
                if (value.length() > 262144) { toast("歌词文本过长"); return; }
                Spinner mode = modes.get(TagEdit.Field.LYRICS);
                if (mode != null) mode.setSelection(1);
                input.setText(LyricsText.normalize(value.toString()));
                input.setSelection(0);
            });
            add(form, paired(copy, paste), 4);
            if (previewUri != null) add(form, quietButton("试听与歌词校准", () -> {
                if (input.getText().toString().trim().isEmpty()) {
                    toast("请先填写或粘贴歌词");
                    return;
                }
                calibration = new LyricsCalibration(MainActivity.this, input, snapshot.seconds);
                calibration.show(previewUri,songName);
            }), 0);
            TextView timing = text("", 12, MUTED);
            add(form, timing, 2);
            Runnable update = () -> {
                String value = LyricsText.normalize(input.getText().toString());
                copy.setEnabled(!value.isEmpty());
                boolean timed = LyricsText.timed(value);
                boolean fits = snapshot == null || LyricsText.usableTiming(value, snapshot.seconds);
                timing.setText(value.isEmpty() ? "未填写歌词" : timed && fits ? "LRC · 带时间轴"
                        : timed ? "时间轴超出音频时长" : "纯文本或时间轴不完整");
                timing.setTextColor(timed && fits ? ACCENT : MUTED);
            };
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence value, int start, int before, int count) { update.run(); }
                @Override public void afterTextChanged(Editable value) {}
            });
            update.run();
        }

        void pickCover(Uri uri) {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("无法读取图片");
                byte[] bytes = Network.bytes(input, TagEdit.MAX_COVER_BYTES);
                LocalLibrary.coverBounds(bytes);
                newCover = bytes;
                clearCover = false;
                renderCover();
            } catch (Exception error) {
                coverStatus.setText(reason(error));
            }
        }

        private void renderCover() {
            byte[] bytes = clearCover ? null : newCover == null ? existingCover : newCover;
            preview.setImageResource(R.drawable.ic_music);
            preview.setContentDescription("封面预览");
            if (bytes != null) {
                try {
                    BitmapFactory.Options bounds = LocalLibrary.coverBounds(bytes);
                    BitmapFactory.Options scaled = new BitmapFactory.Options();
                    scaled.inSampleSize = 1;
                    while (Math.max(bounds.outWidth, bounds.outHeight) / scaled.inSampleSize > 384) {
                        scaled.inSampleSize *= 2;
                    }
                    android.graphics.Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, scaled);
                    if (bitmap != null) preview.setImageBitmap(bitmap);
                } catch (IOException unsupported) {
                    // Preserve embedded artwork that the preview cannot decode.
                }
            }
            coverStatus.setText(clearCover ? "移除现有封面" : newCover != null ? "替换现有封面" : "保留现有封面");
        }

        private TagEdit collect() {
            TagEdit edits = new TagEdit();
            edits.sourceDigest = snapshot == null ? null : snapshot.sourceDigest;
            for (TagEdit.Field field : TagEdit.Field.values()) {
                EditText input = inputs.get(field);
                String value = input.getText().toString().trim();
                if (snapshot != null) {
                    if (value.equals(snapshot.values.getOrDefault(field, "").trim())) continue;
                } else {
                    int mode = modes.get(field).getSelectedItemPosition();
                    if (mode == 0) continue;
                    if (mode == 2) value = "";
                    else if (value.isEmpty()) {
                        input.setError("请输入内容，或选择清空");
                        input.requestFocus();
                        return null;
                    }
                }
                if (!value.isEmpty() && (field == TagEdit.Field.TRACK || field == TagEdit.Field.DISC)
                        && !value.matches("[1-9][0-9]{0,3}(/[1-9][0-9]{0,3})?")) {
                    input.setError("请输入正整数或编号/总数");
                    input.requestFocus();
                    return null;
                }
                edits.values.put(field, value);
                edits.manual.add(field.key);
            }
            edits.replacementCover = newCover;
            edits.clearCover = clearCover;
            if (clearCover || newCover != null) edits.manual.add(org.jaudiotagger.tag.FieldKey.COVER_ART);
            return edits;
        }
    }

    private interface Work { Runnable run() throws Exception; }
    private volatile Thread running;

    private void cancelWork() {
        cancelled = true;
        Thread thread = running;
        if (thread != null) thread.interrupt();
        cancel.setEnabled(false);
        cancelDownload.setEnabled(false);
        if (receivingDownloads) showDownloadStatus("正在取消");
        showStatus("正在取消");
    }

    private void work(String message, Work action) {
        if (task != null) return;
        cancelled = false;
        if (message != null) showStatus(message);
        task = worker.submit(() -> {
            running = Thread.currentThread();
            Runnable done;
            try {
                checkCancelled();
                done = action.run();
            } catch (Exception error) {
                String failure = cancelled ? "任务已取消" : reason(error);
                done = () -> {
                    if (receivingDownloads) showDownloadStatus(failure);
                    showStatus(failure);
                };
            } finally {
                running = null;
                Thread.interrupted();
            }
            Runnable update = done;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                task = null;
                boolean wasHosting = hostingTask;
                hostingTask = false;
                if (wasHosting && !hostedSelection.isEmpty()) {
                    hostedSelection.clear();
                    renderFiles();
                }
                updateActions();
                if (cancelled) {
                    if (receivingDownloads) showDownloadStatus(wasHosting && !hosting.isChecked()
                            ? "临时托管已关闭" : "下载入库任务已取消");
                    showStatus("任务已取消");
                } else {
                    update.run();
                }
                receivingDownloads = false;
                if (task == null && scanDir != null && !pendingShares.isEmpty()) confirmShare();
                updateReviewButtons();
                maybeOfferReview();
            });
        });
        cancel.setEnabled(true);
        cancelDownload.setEnabled(true);
        updateActions();
    }

    private void updateActions() {
        updateReviewButtons();
        boolean busy = task != null;
        refreshResults.setEnabled(!busy);
        boolean hosted = hosting.isChecked();
        hosting.setEnabled(!busy || hosted);
        hostZip.setEnabled(!busy || hosted);
        settings.setEnabled(!busy);
        customizeWebsite.setEnabled(!busy);
        downloadFolder.setEnabled(!busy && !hosted);
        downloadSourceFolder.setEnabled(!busy && !hosted);
        scanDownloads.setEnabled(!busy);
        int selectedDownloads = downloadSelection.size();
        moveDownloads.setVisibility(selectedDownloads > 0 ? View.VISIBLE : View.GONE);
        moveDownloads.setText("导入 " + selectedDownloads + " 项到临时目录");
        moveDownloads.setEnabled(!busy && selectedDownloads > 0);
        cancelDownload.setVisibility(busy && receivingDownloads ? View.VISIBLE : View.GONE);
        importDownloads.setEnabled(!busy);
        openWebsite.setEnabled(!busy && (!hosted || hostingBaseline));
        copyLinks.setEnabled(!busy && !cleanLinks.isEmpty());
        scanFolder.setEnabled(!busy && !hosted);
        saveFolder.setEnabled(!busy && !hosted);
        setupDirectories.setEnabled(!busy && !hosted);
        browseLibrary.setVisibility(saveDir == null ? View.GONE : View.VISIBLE);
        browseLibrary.setEnabled(!busy && saveDir != null);
        archiveFolder.setEnabled(!busy && !hosted);
        boolean only = lrcOnly.isChecked();
        lyrics.setEnabled(!busy && !only);
        metadata.setEnabled(!busy && !only);
        infer.setEnabled(!busy);
        lrcOnly.setEnabled(!busy);
        besideAudio.setEnabled(!busy);
        besideAudio.setVisibility(only ? View.VISIBLE : View.GONE);
        refresh.setEnabled(!busy && scanDir != null);
        selectAll.setEnabled(!busy && !files.isEmpty());
        deletePending.setEnabled(!busy && scanDir != null && !selected.isEmpty());
        selectAll.setText(!files.isEmpty() && selected.size() == files.size() ? "清空" : "全选");
        Uri exportDir = only && besideAudio.isChecked() ? scanDir : saveDir;
        enrich.setEnabled(!busy && exportDir != null && !selected.isEmpty() && (only || archiveConfigurationReady()));
        enrich.setText(only ? "导出 LRC" : selected.isEmpty() ? "补全选中" : "补全 " + selected.size() + " 首");
        int selectionCount = selected.size();
        editTags.setVisibility(selectionCount == 0 ? View.GONE : View.VISIBLE);
        editTags.setText(selectionCount > 1 ? "批量编辑" : "编辑标签");
        editTags.setContentDescription(selectionCount > 1 ? "批量编辑 " + selectionCount + " 首标签" : "编辑所选歌曲标签");
        editTags.setEnabled(!busy && selectionCount > 0);
        count.setVisibility(files.isEmpty() ? View.GONE : View.VISIBLE);
        count.setText(files.isEmpty() ? "" : !only && archiveDir == null ? "请设置原始目录"
                : files.size() + " 首 · " + (hostedSelection.isEmpty() ? "已选 " + selectionCount : "托管补全中 " + hostedSelection.size() + " 首"));
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        cancel.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void checkCancelled() throws IOException {
        if (cancelled) throw new IOException("任务已取消");
        LocalLibrary.checkInterrupted();
    }

    private void say(String message) {
        runOnUiThread(() -> { if (!isDestroyed() && !cancelled) showStatus(message); });
    }

    private void showStatus(String message) {
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showDownloadStatus(String message) {
        downloadStatus.setText(message);
        downloadStatus.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String reason(Exception error) {
        if (error instanceof SecurityException) return "文件授权已失效，请重新选择目录";
        String message = error.getMessage();
        return message == null || message.isEmpty() ? "操作失败" : message.substring(0, Math.min(message.length(), 180));
    }

    @Override protected void onStop() {
        if (tagEditor != null && tagEditor.calibration != null) tagEditor.calibration.close();
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelled = true;
        hostingHandler.removeCallbacks(hostingPoll);
        if (hosting != null && hosting.isChecked()) stopService(new Intent(this, HostingService.class));
        worker.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout section(LinearLayout parent, int color) {
        LinearLayout section = column();
        section.setPadding(dp(20), dp(14), dp(20), dp(18));
        FrameLayout band = centered(section);
        band.setBackgroundColor(color);
        add(parent, band, 0);
        return section;
    }

    private LinearLayout sectionTitle(LinearLayout section, String title, int icon, int iconColor) {
        LinearLayout row = row();
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setImageTintList(ColorStateList.valueOf(iconColor));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(image, new LinearLayout.LayoutParams(dp(21), dp(21)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.leftMargin = dp(9);
        TextView label = heading(title, 17);
        label.setAccessibilityHeading(true);
        row.addView(label, params);
        add(section, row, 0);
        return row;
    }

    private void groupTitle(LinearLayout parent, String title, int space) {
        TextView label = heading(title, 13);
        label.setTextColor(MUTED);
        label.setAccessibilityHeading(true);
        add(parent, label, space);
    }

    private TextView statusText() {
        TextView label = text("", 13, MUTED);
        label.setPadding(dp(12), dp(10), dp(12), dp(10));
        label.setBackground(shape(PAPER, Color.TRANSPARENT));
        return label;
    }

    private ColorStateList controlColors() {
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled},
                {android.R.attr.state_checked}, {}}, new int[]{0xffa6afb6, ACCENT, 0xff7f8b94});
    }

    private DirectoryButton directoryRow(LinearLayout parent, String label, Runnable choose) {
        DirectoryButton action = new DirectoryButton(label, choose);
        add(parent, action, 2);
        divider(parent, 0);
        return action;
    }

    private final class DirectoryButton extends Button {
        private final String label;

        DirectoryButton(String label, Runnable choose) {
            super(MainActivity.this);
            this.label = label;
            configureButton(this, "", false, choose);
            setMinHeight(dp(60));
            setTextSize(14);
            setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            setPadding(dp(2), dp(8), dp(2), dp(8));
            setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
            setSingleLine(false);
            setMaxLines(3);
            setEllipsize(TextUtils.TruncateAt.END);
            setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            setCompoundDrawablePadding(dp(10));
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_folder, 0, R.drawable.ic_chevron, 0);
            setCompoundDrawableTintList(ColorStateList.valueOf(BLUE));
            setPath("未选择");
        }

        void setPath(String path) {
            if (path.isEmpty()) path = "内部存储";
            int last = path.lastIndexOf('/');
            String displayPath = last > 0 && last + 1 < path.length() && path.length() > 32
                    ? "…/" + path.substring(last + 1) : path;
            SpannableString labelAndPath = new SpannableString(label + "\n" + displayPath);
            int start = label.length() + 1;
            labelAndPath.setSpan(new ForegroundColorSpan(INK), 0, label.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            labelAndPath.setSpan(new RelativeSizeSpan(0.90f), start, labelAndPath.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            labelAndPath.setSpan(new ForegroundColorSpan(path.equals("未选择") ? AMBER_INK : MUTED),
                    start, labelAndPath.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            setText(labelAndPath);
            setContentDescription(label + "，" + path);
            setTooltipText(path);
        }
    }

    private CheckBox option(String label, String key, boolean fallback) {
        CheckBox option = new CheckBox(this);
        option.setText(label);
        option.setTextSize(14);
        option.setTextColor(INK);
        option.setButtonTintList(controlColors());
        option.setMinHeight(dp(48));
        option.setPadding(dp(2), dp(4), dp(4), dp(4));
        option.setChecked(prefs.getBoolean(key, fallback));
        option.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(key, checked).apply());
        return option;
    }

    private EditText field(LinearLayout form, String label, String value, int lines, int limit) {
        add(form, heading(label, 14), 10);
        EditText field = new EditText(this);
        field.setTextSize(14);
        field.setTextColor(INK);
        field.setSingleLine(lines == 1);
        field.setMinLines(lines);
        field.setMaxLines(Math.max(1, lines + 1));
        field.setMinHeight(dp(48));
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        field.setHintTextColor(MUTED);
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, shape(Color.WHITE, ACCENT));
        background.addState(new int[0], shape(PAPER, LINE));
        field.setBackground(background);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        field.setContentDescription(label);
        field.setText(value);
        add(form, field, 5);
        return field;
    }

    private LinearLayout dialogForm() {
        LinearLayout form = column();
        form.setPadding(dp(22), 0, dp(22), dp(12));
        return form;
    }

    private ScrollView dialogScroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        return scroll;
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button button = new Button(this);
        configureButton(button, label, primary, action);
        return button;
    }

    private void configureButton(Button button, String label, boolean primary, Runnable action) {
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinHeight(dp(48));
        button.setMinWidth(dp(58));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setStateListAnimator(null);
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{DISABLED, primary ? Color.WHITE : INK}));
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(states[0], shape(0xffedf0f2, Color.TRANSPARENT));
        background.addState(states[1], ripple(primary ? ACCENT : PAPER, primary ? ACCENT : LINE));
        button.setBackground(background);
        button.setOnClickListener(view -> action.run());
    }

    private Button quietButton(String label, Runnable action) {
        Button button = button(label, false, action);
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{DISABLED, ACCENT}));
        button.setBackground(ripple(Color.TRANSPARENT, Color.TRANSPARENT));
        return button;
    }

    private RippleDrawable ripple(int color, int line) {
        return new RippleDrawable(ColorStateList.valueOf(color == ACCENT ? 0x39ffffff : 0x20006b5d),
                shape(color, line), shape(Color.WHITE, Color.TRANSPARENT));
    }

    private GradientDrawable shape(int color, int line) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(8));
        drawable.setStroke(dp(1), line);
        return drawable;
    }

    private TextView heading(String value, int size) {
        TextView title = text(value, size, INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return title;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout paired(View first, View second) {
        android.content.res.Configuration config = getResources().getConfiguration();
        if (config.screenWidthDp < 335 || config.fontScale >= 1.35f) {
            LinearLayout stack = column();
            add(stack,first,0);
            add(stack,second,2);
            return stack;
        }
        LinearLayout group = row();
        group.setGravity(Gravity.TOP);
        group.addView(first, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1);
        right.setMarginStart(dp(8));
        group.addView(second, right);
        return group;
    }

    private FrameLayout centered(View content) {
        FrameLayout frame = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                content.getLayoutParams().width = Math.min(dp(640), MeasureSpec.getSize(widthSpec));
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        frame.addView(content, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        return frame;
    }

    private void divider(LinearLayout parent, int space) {
        View rule = new View(this);
        rule.setBackgroundColor(LINE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.topMargin = dp(space);
        parent.addView(rule, params);
    }

    private void add(LinearLayout parent, View child, int space) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(space);
        parent.addView(child, params);
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
