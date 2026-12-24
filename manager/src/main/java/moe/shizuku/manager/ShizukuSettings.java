package moe.shizuku.manager;

import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import java.lang.annotation.Retention;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import moe.shizuku.manager.service.WatchdogService;
import moe.shizuku.manager.receiver.BootCompleteReceiver;
import moe.shizuku.manager.receiver.WatchdogAlarmReceiver;
import moe.shizuku.manager.utils.AppLocale;
import moe.shizuku.manager.utils.Token;
import moe.shizuku.manager.utils.EmptySharedPreferencesImpl;
import moe.shizuku.manager.utils.EnvironmentUtils;
import static java.lang.annotation.RetentionPolicy.SOURCE;

public class ShizukuSettings {

    public static final String NAME = "settings";
    public static class Keys {
        public static final String KEY_START_ON_BOOT = "start_on_boot";
        public static final String KEY_ADB_WITHOUT_DEVELOPER_OPTIONS = "adb_without_developer_options";
        public static final String KEY_ADB_WITHOUT_DEVELOPER_OPTIONS_AFTER_START = "adb_without_developer_options_after_start";
        public static final String KEY_WATCHDOG = "watchdog";
        public static final String KEY_SERVER_RAN_SINCE_BOOT = "server_ran_since_boot";
        public static final String KEY_BOOT_COUNT = "boot_count";
        public static final String KEY_TCP_MODE = "tcp_mode";
        public static final String KEY_TCP_PORT = "tcp_port";
        public static final String KEY_AUTO_DISABLE_USB_DEBUGGING = "auto_disable_usb_debugging";
        public static final String KEY_AUTO_DISABLE_USB_DEBUGGING_AFTER_START = "auto_disable_usb_debugging_after_start";
        public static final String KEY_AUTO_DISABLE_WIRELESS_DEBUGGING = "auto_disable_wireless_debugging";
        public static final String KEY_AUTO_DISABLE_WIRELESS_DEBUGGING_AFTER_START = "auto_disable_wireless_debugging_after_start";

        /** Whether the ringer mode is kept at its pre-lock value while the keyguard is up. */
        public static final String KEY_RINGER_LOCK = "ringer_lock";

        /** The mode that watch is holding, or -1 when it is not holding one. */
        public static final String KEY_RINGER_LOCK_MODE = "ringer_lock_mode";
        public static final String KEY_LANGUAGE = "language";
        public static final String KEY_TRANSLATION = "translation";
        public static final String KEY_TRANSLATION_CONTRIBUTORS = "translation_contributors";
        public static final String KEY_LIGHT_THEME = "light_theme";
        public static final String KEY_NIGHT_MODE = "night_mode";
        public static final String KEY_BLACK_NIGHT_THEME = "black_night_theme";

        /** Black only the page behind the content, leaving cards and dialogs on dark grey. */
        public static final String KEY_AMOLED_BACKGROUND_ONLY = "amoled_background_only";

        /** The seed colour for the non-system palette, as #RRGGBB. */
        public static final String KEY_ACCENT_COLOR = "accent_color";

        /** The material-kolor palette style used with the accent colour. */
        public static final String KEY_PALETTE_STYLE = "palette_style";

        /** Stronger text and outline colours than the palette normally gives. */
        public static final String KEY_HIGH_CONTRAST = "high_contrast";

        public static final String KEY_USE_SYSTEM_COLOR = "use_system_color";
        /** Whether the floating navigation bar stays visible when a page scrolls. */
        public static final String KEY_ALWAYS_SHOW_NAVIGATION_BAR = "always_show_navigation_bar";

        /** Whether long lists show the floating button that returns them to the top. */
        public static final String KEY_SHOW_SCROLL_TO_TOP = "show_scroll_to_top";

        /** Whether quick tiles refuse changes while the device is locked. */
        public static final String KEY_SECURE_QUICK_TILES = "secure_quick_tiles";

        /** The modes the network mode tile steps through, as comma-separated enum names. */
        public static final String KEY_NETWORK_MODE_CYCLE = "network_mode_cycle";

        /** The SIM the network mode tile targets: 0 auto, 1 SIM 1, 2 SIM 2, 3 both. */
        public static final String KEY_NETWORK_MODE_TARGET_SIM = "network_mode_target_sim";

        /** Whether creating a grant has to be confirmed with device authentication. */
        public static final String KEY_REQUIRE_GRANT_AUTHENTICATION = "require_grant_authentication";
        public static final String KEY_UPDATE_MODE = "update_mode";

        /** The newest release a background check has already notified about. */
        public static final String KEY_LAST_NOTIFIED_UPDATE = "last_notified_update";
        public static final String KEY_HELP = "help";
        public static final String KEY_REPORT_BUG = "report_bug";
        public static final String KEY_LEGACY_PAIRING = "legacy_pairing";
        public static final String KEY_CATEGORY_ADVANCED = "category_advanced";
        public static final String KEY_MANUALLY_STOPPED = "manually_stopped";
        public static final String KEY_LAST_ADB_TRANSPORT = "last_adb_transport";

        /**
         * Whether this app's ADB key is paired with the device. There is no system flag to
         * read, so this is the result of the last pairing or wireless handshake, kept as a
         * record rather than asked of the platform.
         */
        public static final String KEY_ADB_PAIRED = "adb_paired";

        /**
         * The version of the accessibility service declaration last applied. An enabled
         * service keeps the declaration it was bound with, so a changed declaration is only
         * seen after the service is bound again.
         */
        public static final String KEY_ACCESSIBILITY_CONFIG_VERSION =
                "accessibility_config_version";

        /** The port a start last reached adbd on, whatever kind of port it was. */
        public static final String KEY_LAST_ADB_PORT = "last_adb_port";

        /** The boot the port above was recorded in: a wireless port is only good for that boot. */
        public static final String KEY_LAST_ADB_PORT_BOOT = "last_adb_port_boot";
        public static final String KEY_START_METHOD = "start_method";
        public static final String KEY_RUNNING_START_METHOD = "running_start_method";
        public static final String KEY_WAIT_FOR_WIFI = "wait_for_wifi";

        /** Whether a Root start with no root may fall back to an ADB start. */
        public static final String KEY_ADB_FALLBACK = "adb_fallback";
        public static final String KEY_FORCE_WIRELESS_DEBUGGING = "force_wireless_debugging";

        /** How many attempts the current no-network start has made, carried across workers. */
        public static final String KEY_FORCED_START_ATTEMPTS = "forced_start_attempts";
        public static final String KEY_LAST_VERIFIED_ADB_PORT = "last_verified_adb_port";

        /** The build fingerprint on which a local-only hotspot was seen to take the Wi-Fi client down. */
        public static final String KEY_HOTSPOT_DISPLACES_WIFI_BUILD = "hotspot_displaces_wifi_build";

        public static final String KEY_SYSTEM_START_METHOD = "system_start_method";

        /** Whether the start and stop intents have to carry the auth token. */
        public static final String KEY_REQUIRE_INTENT_TOKEN = "require_intent_token";

        /** Whether single-APK installs and uninstalls hand off directly to Android's default handlers. */
        public static final String KEY_USE_DEFAULT_PACKAGE_HANDLER = "use_default_package_handler";

        /** Whether split bundles (.apks/.apkm/.xapk) also open in the default installer when enabled. */
        public static final String KEY_USE_DEFAULT_HANDLER_FOR_SPLITS = "use_default_handler_for_splits";

        /** Whether the guided first-run setup has been completed or skipped. */
        public static final String KEY_SETUP_DONE = "setup_done";

        /** Whether Dhizuku is enabled (shares Device Owner access with granted apps). */
        public static final String KEY_DHIZUKU_MODE = "dhizuku_mode";

        /** Whether the experimental Profile Owner mode is offered when Device Owner is blocked. */
        public static final String KEY_DHIZUKU_LIMITED_MODE = "dhizuku_limited_mode";

        /** Whether the user turned Dhizuku sharing off by hand; stops auto-enable from turning it on again. */
        public static final String KEY_DHIZUKU_SHARING_USER_DISABLED = "dhizuku_sharing_user_disabled";

        /** Whether Freeze uses Device Owner suspension when Shizuku-Next is the owner. */
        public static final String KEY_DPM_FREEZE_ENABLED = "dpm_freeze_enabled";

        /** Serialized per-app disabled API scopes: pkg:scope|scope;... */
        public static final String KEY_PER_APP_DISABLED_SCOPES = "per_app_disabled_scopes";

        /** Packages that keep shell commands while a tool API scope is off. */
        public static final String KEY_SHELL_ALLOWED_PACKAGES = "shell_allowed_packages";
    }

    public static class UpdateMode {
        public static final int OFF = 0;
        public static final int STABLE = 1;
        public static final int BETA = 2;
    }

    private static SharedPreferences sPreferences;

    public static SharedPreferences getPreferences() {
        return sPreferences;
    }

    @NonNull
    private static Context getSettingsStorageContext(@NonNull Context context) {
        Context storageContext;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            storageContext = context.createDeviceProtectedStorageContext();
        } else {
            storageContext = context;
        }

        storageContext = new ContextWrapper(storageContext) {
            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                try {
                    return super.getSharedPreferences(name, mode);
                } catch (IllegalStateException e) {
                    // SharedPreferences in credential encrypted storage are not available until after user is unlocked
                    return new EmptySharedPreferencesImpl();
                }
            }
        };

        return storageContext;
    }

    public static void initialize(Context context) {
        if (sPreferences == null) {
            sPreferences = getSettingsStorageContext(context)
                .getSharedPreferences(NAME, Context.MODE_PRIVATE);
        }
    }

    /**
     * Whether the guided setup has already been seen, one way or the other.
     *
     * Skipping it counts as seen: a setup that comes back is a setup that nags. What skipping
     * leaves undone still shows on the home screen, so nothing is lost by not asking again.
     *
     * Installs that predate the setup must not meet it on their first launch after updating,
     * so the first read decides for them. A genuinely new install is the one where the package's
     * update time still equals its install time: every update moves the former and leaves the
     * latter alone.
     */
    public static boolean isSetupDone(Context context) {
        SharedPreferences prefs = getPreferences();
        if (prefs.contains(Keys.KEY_SETUP_DONE)) {
            return prefs.getBoolean(Keys.KEY_SETUP_DONE, true);
        }

        boolean freshInstall = true;
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            // A minute of slack, for a package manager that stamps the two fields in two calls.
            freshInstall = info.lastUpdateTime - info.firstInstallTime < 60_000L;
        } catch (PackageManager.NameNotFoundException ignored) {
        }

        prefs.edit().putBoolean(Keys.KEY_SETUP_DONE, !freshInstall).apply();
        return !freshInstall;
    }

    public static void setSetupDone() {
        getPreferences().edit().putBoolean(Keys.KEY_SETUP_DONE, true).apply();
    }

    /**
     * Which method a start uses. This is what the Start button, start on boot,
     * the watchdog and the start intents all follow, so "start" behaves the same
     * everywhere instead of guessing from whichever method happened to work last.
     */
    @IntDef({
        StartMethod.WIRELESS,
        StartMethod.USB,
        StartMethod.SYSTEM,
        StartMethod.ROOT,
        StartMethod.WIRELESS_NO_NETWORK,
    })
    @Retention(SOURCE)
    public @interface StartMethod {
        int WIRELESS = 0;
        int USB = 1;
        int SYSTEM = 2;
        int ROOT = 3;

        /**
         * Wireless debugging with the no-network experiment pinned on for this attempt.
         * Older builds also saved it as a distinct method, offered only while the experiment
         * was enabled. That kept two settings from disagreeing, but turning on the experiment
         * could replace an unrelated default. Keep the pin for queued work and derive it from
         * the wireless option for new requests, leaving ordinary wireless fallback available.
         */
        int WIRELESS_NO_NETWORK = 4;
    }

    @StartMethod
    public static synchronized int getStartMethod() {
        SharedPreferences prefs = getPreferences();
        if (prefs.contains(Keys.KEY_START_METHOD)) {
            int stored = prefs.getInt(Keys.KEY_START_METHOD, StartMethod.WIRELESS);
            int method = stored == StartMethod.WIRELESS_NO_NETWORK ? StartMethod.WIRELESS : stored;
            // Wireless debugging is Android 11 and newer. A setting carried over from a newer
            // device, or stored before this check existed, would otherwise send every start to
            // a method this Android version cannot run. Android never becomes older, so the
            // stored choice can be moved to USB for good.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && method == StartMethod.WIRELESS) {
                method = StartMethod.USB;
            }
            if (method != stored) {
                SharedPreferences.Editor editor = prefs.edit().putInt(Keys.KEY_START_METHOD, method);
                if (method == StartMethod.WIRELESS && !prefs.contains(Keys.KEY_FORCE_WIRELESS_DEBUGGING)) {
                    editor.putBoolean(Keys.KEY_FORCE_WIRELESS_DEBUGGING, true);
                }
                editor.apply();
            }
            return method;
        }

        // Nothing chosen yet, on a phone that has just been set up: follow how the server was
        // last launched, which is what this did before there was a setting at all.
        //
        // Written down here, on the first read, rather than worked out again on every read. The
        // last launch is an observation, and a wireless start made as the root fallback is an
        // observation too: reading it afresh meant that one fallback rewrote the method that was
        // never meant to be touched, so root coming back changed nothing and the app and the
        // watchdog kept starting over wireless. Frozen, the choice survives what a start does.
        @StartMethod int method = getLastLaunchMode() == LaunchMethod.ROOT
                ? StartMethod.ROOT
                : Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? StartMethod.WIRELESS
                : StartMethod.USB;
        prefs.edit().putInt(Keys.KEY_START_METHOD, method).apply();
        return method;
    }

    public static synchronized void setStartMethod(@StartMethod int method) {
        getPreferences().edit().putInt(Keys.KEY_START_METHOD, method).apply();
    }

    private static final int START_METHOD_UNRECORDED = -1;

    /**
     * How the server that is running now was started. Kept separately from
     * [getStartMethod] (which is what the next start will use), so the UI can show both
     * and they can't be mistaken for each other. [START_METHOD_UNRECORDED] means no
     * start of ours launched it e.g. it was started by another tool.
     */
    public static int getRunningStartMethod() {
        return getPreferences().getInt(Keys.KEY_RUNNING_START_METHOD, START_METHOD_UNRECORDED);
    }

    public static void setRunningStartMethod(@StartMethod int method) {
        getPreferences().edit().putInt(Keys.KEY_RUNNING_START_METHOD, method).apply();
    }

    @IntDef({
        LaunchMethod.UNKNOWN,
        LaunchMethod.ROOT,
        LaunchMethod.ADB,
    })
    @Retention(SOURCE)
    public @interface LaunchMethod {
        int UNKNOWN = -1;
        int ROOT = 0;
        int ADB = 1;
    }

    /** Which method was observed to work last informational (status card, transport). */
    @LaunchMethod
    public static int getLastLaunchMode() {
        return getPreferences().getInt("mode", LaunchMethod.UNKNOWN);
    }

    public static void setLastLaunchMode(@LaunchMethod int method) {
        getPreferences().edit().putInt("mode", method).apply();
    }

    public static boolean getAutoDisableUsbDebugging() {
        return getPreferences().getBoolean(Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, false);
    }

    /** Whether USB debugging is also switched off after Shizuku starts. */
    public static boolean getAutoDisableUsbDebuggingAfterStart() {
        return getPreferences().getBoolean(Keys.KEY_AUTO_DISABLE_USB_DEBUGGING_AFTER_START, false);
    }

    /**
     * Wireless debugging is left on by default that is what lets Shizuku restart with
     * no Wi-Fi and USB debugging off so turning it off when stopping is opt-in.
     */
    public static boolean getAutoDisableWirelessDebugging() {
        return getPreferences().getBoolean(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING, false);
    }

    /** Whether wireless debugging is also switched off after Shizuku starts. */
    public static boolean getAutoDisableWirelessDebuggingAfterStart() {
        return getPreferences().getBoolean(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING_AFTER_START, false);
    }

    /** Whether the ringer mode is kept at its pre-lock value while the keyguard is up. */
    public static boolean getRingerLock() {
        return getPreferences().getBoolean(Keys.KEY_RINGER_LOCK, false);
    }

    public static void setRingerLock(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_RINGER_LOCK, enable).apply();
    }

    /** The ringer mode the watch is holding, or -1 when it is not holding one. */
    public static int getRingerLockMode() {
        return getPreferences().getInt(Keys.KEY_RINGER_LOCK_MODE, -1);
    }

    public static void setRingerLockMode(int mode) {
        getPreferences().edit().putInt(Keys.KEY_RINGER_LOCK_MODE, mode).apply();
    }

    /** The newest release a background check has already offered in a notification. */
    public static String getLastNotifiedUpdate() {
        return getPreferences().getString(Keys.KEY_LAST_NOTIFIED_UPDATE, "");
    }

    public static void setLastNotifiedUpdate(String version) {
        getPreferences().edit().putString(Keys.KEY_LAST_NOTIFIED_UPDATE, version).apply();
    }

    /**
     * Whether the start and stop intents have to carry the auth token.
     *
     * On by default, because with it off any app on the device can start and stop Shizuku,
     * and the token is what keeps that to the apps the token was given to. Off is for people
     * who drive several devices from one Tasker or MacroDroid task: the token is generated per
     * install, so the same task has to be edited for every phone, and the automation intents
     * for the watchdog are already token-free, which makes the inconsistency the harder thing
     * to explain. It is the user's risk to take, and the screen that turns it off says so.
     */
    public static boolean getRequireIntentToken() {
        return getPreferences().getBoolean(Keys.KEY_REQUIRE_INTENT_TOKEN, true);
    }

    public static void setRequireIntentToken(boolean require) {
        getPreferences().edit().putBoolean(Keys.KEY_REQUIRE_INTENT_TOKEN, require).apply();
    }

    public static String getAuthToken() {
        String authToken = getPreferences().getString("auth_token", null);
        if (authToken == null || authToken.isEmpty()) {
            authToken = generateAuthToken();
        }
        return authToken;
    }

    public static String generateAuthToken() {
        String token = Token.generateToken();
        getPreferences().edit().putString("auth_token", token).apply();
        return token;
    }

    /**
     * Whether the user asked for a start after a reboot.
     *
     * This is the stored setting, not the state of [BootCompleteReceiver]: the receiver is
     * shared with "ADB without Developer options", so reading the component back made the
     * setting unable to turn itself on - the write asked whether it was already enabled.
     */
    public static boolean getStartOnBoot(Context context) {
        return getPreferences().getBoolean(Keys.KEY_START_ON_BOOT, false);
    }

    public static void setStartOnBoot(Context context, boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_START_ON_BOOT, enable).apply();
        updateBootReceiver(context);
    }

    /**
     * Keep ADB on while Developer options is off, so Shizuku can still start there.
     *
     * The boot receiver is what puts the ADB settings back after a reboot, which is why it
     * is enabled for this as well as for start on boot: without it the first reboot would
     * undo the whole point of the setting.
     */
    public static boolean getAdbWithoutDeveloperOptions() {
        return getPreferences().getBoolean(Keys.KEY_ADB_WITHOUT_DEVELOPER_OPTIONS, false);
    }

    /** Whether Developer options is hidden again after Shizuku starts. */
    public static boolean getAdbWithoutDeveloperOptionsAfterStart() {
        return getPreferences().getBoolean(Keys.KEY_ADB_WITHOUT_DEVELOPER_OPTIONS_AFTER_START, false);
    }

    public static void setAdbWithoutDeveloperOptions(Context context, boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_ADB_WITHOUT_DEVELOPER_OPTIONS, enable).apply();
        updateBootReceiver(context);
    }

    /**
     * The receiver is needed by either setting, so it follows both of them. This also runs on
     * every app start: installs written while the setting read the component back have the
     * preference on but the receiver still disabled, and this puts them right again.
     */
    public static void updateBootReceiver(Context context) {
        boolean needed = getStartOnBoot(context) || getAdbWithoutDeveloperOptions();
        ComponentName bootCompleteReceiver = new ComponentName(context.getPackageName(), BootCompleteReceiver.class.getName());
        context.getPackageManager().setComponentEnabledSetting(
            bootCompleteReceiver,
            needed ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        );
    }
    
    public static boolean getWatchdog() {
        return getPreferences().getBoolean(Keys.KEY_WATCHDOG, false);
    }

    public static boolean isWatchdogRunning() {
        return WatchdogService.isRunning();
    }

    /**
     * True while the last stop was requested by the user (as opposed to a crash or
     * the system killing the server). Suppresses the watchdog's proactive
     * "server is dead, restart it" check. Cleared whenever a start is requested
     * from any entry point and whenever the server is confirmed RUNNING.
     */
    public static boolean getManuallyStopped() {
        return getPreferences().getBoolean(Keys.KEY_MANUALLY_STOPPED, false);
    }

    public static void setManuallyStopped(boolean stopped) {
        getPreferences().edit().putBoolean(Keys.KEY_MANUALLY_STOPPED, stopped).apply();
    }

    /**
     * Whether the server has run since the device last booted.
     *
     * This is what lets the watchdog tell a server that died from one that was never started:
     * with start on boot off, a reboot leaves it down on purpose, and that is not an outage to
     * recover from. Set true by a start request or a confirmed RUNNING state, and cleared when a
     * new boot is noticed.
     */
    public static boolean getServerRanSinceBoot() {
        return getPreferences().getBoolean(Keys.KEY_SERVER_RAN_SINCE_BOOT, false);
    }

    public static void setServerRanSinceBoot(boolean ran) {
        getPreferences().edit().putBoolean(Keys.KEY_SERVER_RAN_SINCE_BOOT, ran).apply();
    }

    /**
     * Whether the watchdog may start the server right now.
     *
     * Two ways to say yes: the user asked for a start at boot, or the server has run in this boot
     * and is therefore a server worth keeping alive. With both off, the watchdog watches and waits.
     */
    public static boolean isWatchdogStartAllowed() {
        return getPreferences().getBoolean(Keys.KEY_START_ON_BOOT, false) || getServerRanSinceBoot();
    }

    /**
     * Forgets the server's run state when the device has rebooted since the last read.
     *
     * BOOT_COUNT is the platform's own count, so this does not depend on a clock that can move,
     * and it works even when the boot receiver is disabled because both settings that need it
     * are off: the app is still started at boot by WorkManager, and this runs there.
     */
    public static void noteBootIfNeeded(Context context) {
        int bootCount = Settings.Global.getInt(
                context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (bootCount <= 0) return;

        int stored = getPreferences().getInt(Keys.KEY_BOOT_COUNT, -1);
        if (bootCount == stored) return;

        getPreferences().edit()
                .putInt(Keys.KEY_BOOT_COUNT, bootCount)
                .putBoolean(Keys.KEY_SERVER_RAN_SINCE_BOOT, false)
                .apply();
    }

    public static final int ADB_TRANSPORT_UNKNOWN = 0;
    // Started over wireless debugging (TLS)
    public static final int ADB_TRANSPORT_TLS = 1;
    // Started over the classic adb TCP port (USB debugging)
    public static final int ADB_TRANSPORT_TCP = 2;

    public static int getLastAdbTransport() {
        return getPreferences().getInt(Keys.KEY_LAST_ADB_TRANSPORT, ADB_TRANSPORT_UNKNOWN);
    }

    public static void setLastAdbTransport(int transport) {
        getPreferences().edit().putInt(Keys.KEY_LAST_ADB_TRANSPORT, transport).apply();
    }

    /**
     * Whether the device trusts this app's ADB key.
     *
     * Asked as a record, because the platform publishes none: a pairing is a key the device
     * accepted once and keeps, and the only proof is a handshake that uses it. The record is
     * written when a pairing or a wireless handshake succeeds, and cleared when a handshake says
     * the key is not trusted. An install from before the record existed answers with the last
     * transport: a start over wireless debugging was that handshake, so it is proof the key was
     * trusted then.
     */
    public static boolean getAdbPaired() {
        SharedPreferences prefs = getPreferences();
        if (prefs.contains(Keys.KEY_ADB_PAIRED)) {
            return prefs.getBoolean(Keys.KEY_ADB_PAIRED, false);
        }
        return getLastAdbTransport() == ADB_TRANSPORT_TLS;
    }

    public static void setAdbPaired(boolean paired) {
        getPreferences().edit().putBoolean(Keys.KEY_ADB_PAIRED, paired).apply();
    }

    public static int getAccessibilityConfigVersion() {
        return getPreferences().getInt(Keys.KEY_ACCESSIBILITY_CONFIG_VERSION, 0);
    }

    public static void setAccessibilityConfigVersion(int version) {
        getPreferences().edit().putInt(Keys.KEY_ACCESSIBILITY_CONFIG_VERSION, version).apply();
    }

    /**
     * The port the last start reached adbd on, or -1 when no start has recorded one.
     *
     * Worth remembering because a wireless debugging port is random per boot: without it the only
     * way back to adbd is the mDNS search, which is what made a wireless start take fifteen seconds
     * where the rest of the app was instant. It is a hint rather than a fact - the port is probed
     * before it is used, and a stale one fails at the handshake.
     */
    public static int getLastAdbPort() {
        return getPreferences().getInt(Keys.KEY_LAST_ADB_PORT, -1);
    }

    public static void setLastAdbPort(int port) {
        getPreferences().edit().putInt(Keys.KEY_LAST_ADB_PORT, port).apply();
    }

    /**
     * The platform's boot count at the time {@link #getLastAdbPort()} was recorded, or -1 when it
     * was not (a port saved by a version before this existed, or a platform without the count).
     */
    public static int getLastAdbPortBoot() {
        return getPreferences().getInt(Keys.KEY_LAST_ADB_PORT_BOOT, -1);
    }

    public static void setLastAdbPortBoot(int bootCount) {
        getPreferences().edit().putInt(Keys.KEY_LAST_ADB_PORT_BOOT, bootCount).apply();
    }

    /**
     * When enabled, unattended background restarts wait for an unmetered Wi-Fi
     * connection before attempting discovery. User-initiated starts never wait.
     */
    public static boolean getWaitForWifi() {
        return getPreferences().getBoolean(Keys.KEY_WAIT_FOR_WIFI, true);
    }

    public static void setWaitForWifi(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_WAIT_FOR_WIFI, enable).apply();
    }

    /**
     * Whether a Root start with no root shell may fall back to wireless or USB debugging.
     *
     * Off by default: choosing Root then means root or a clear failure, rather than a start over
     * ADB that switches the debugging settings on. The setting stays Root either way, so root
     * coming back needs no re-pick.
     */
    public static boolean getAdbFallback() {
        return getPreferences().getBoolean(Keys.KEY_ADB_FALLBACK, false);
    }

    public static void setAdbFallback(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_ADB_FALLBACK, enable).apply();
    }

    /**
     * Keep wireless debugging on without a Wi-Fi network by asking for it over and over,
     * the way the Settings toggle cannot be asked while offline.
     *
     * Off by default, and deliberately so: what makes it work is a platform bug, so it can
     * stop working after a system update, and it asks for a state a managed device would
     * normally refuse to grant. Nothing relies on it, so a start that cannot use it simply
     * behaves as it did before.
     */
    public static boolean startsWithoutWifi(@StartMethod int method) {
        return method == StartMethod.WIRELESS_NO_NETWORK
                || (method == StartMethod.WIRELESS && getForceWirelessDebugging());
    }

    public static boolean getForceWirelessDebugging() {
        return getPreferences().getBoolean(Keys.KEY_FORCE_WIRELESS_DEBUGGING, false);
    }

    public static void setForceWirelessDebugging(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_FORCE_WIRELESS_DEBUGGING, enable).apply();
    }

    /**
     * How many attempts the current no-network start has made, carried across workers.
     *
     * WorkManager's own retry count is not always visible to the new worker, so the attempt number
     * is kept here as well. A new start resets it; a retry reads the value the previous attempt
     * saved.
     */
    public static int getForcedStartAttempts() {
        return getPreferences().getInt(Keys.KEY_FORCED_START_ATTEMPTS, 0);
    }

    public static void setForcedStartAttempts(int attempts) {
        getPreferences().edit().putInt(Keys.KEY_FORCED_START_ATTEMPTS, attempts).apply();
    }

    /** Historical hint only. Old persist_adb_port flags never authorize a write. */
    public static int getLastVerifiedAdbPort() {
        return getPreferences().getInt(Keys.KEY_LAST_VERIFIED_ADB_PORT, -1);
    }

    public static void setLastVerifiedAdbPort(int port) {
        getPreferences().edit().putInt(Keys.KEY_LAST_VERIFIED_ADB_PORT, port).apply();
    }

    /**
     * The build fingerprint on which a local-only hotspot was seen to take the Wi-Fi client down,
     * or null. A platform can say its radio does both and still not do it; what was seen wins.
     */
    @Nullable
    public static String getHotspotDisplacesWifiBuild() {
        return getPreferences().getString(Keys.KEY_HOTSPOT_DISPLACES_WIFI_BUILD, null);
    }

    public static void setHotspotDisplacesWifiBuild(@Nullable String fingerprint) {
        getPreferences().edit().putString(Keys.KEY_HOTSPOT_DISPLACES_WIFI_BUILD, fingerprint).apply();
    }

    /**
     * Which method the "Start (system)" card uses to launch Shizuku under the
     * system UID: the built-in device exploit, or an external/custom launch.
     */
    public static final String SYSTEM_START_EXPLOIT = "exploit";
    public static final String SYSTEM_START_CUSTOM = "custom";

    public static String getSystemStartMethod() {
        return getPreferences().getString(Keys.KEY_SYSTEM_START_METHOD, SYSTEM_START_CUSTOM);
    }

    public static void setSystemStartMethod(String method) {
        getPreferences().edit().putString(Keys.KEY_SYSTEM_START_METHOD, method).apply();
    }

    public static void setWatchdog(Context context, boolean enable) {
        if (enable) {
            WatchdogService.start(context);
        } else {
            WatchdogService.stop(context);
        }
        getPreferences().edit().putBoolean(Keys.KEY_WATCHDOG, enable).apply();
        // After the preference, not before: the alarm's own schedule() reads that preference to
        // decide whether it should exist at all. Cancelling on the way off is the half that
        // matters - a backstop left armed would start the watchdog again after the user had
        // switched it off, which is the one thing it must never do.
        if (enable) {
            WatchdogAlarmReceiver.schedule(context);
        } else {
            WatchdogAlarmReceiver.cancel(context);
        }
        return;
    }

    public static boolean getTcpMode() {
        return getPreferences().getBoolean(Keys.KEY_TCP_MODE, true);
    }

    public static void setTcpMode(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_TCP_MODE, enable).apply();
    }

    public static int getTcpPort() {
        try {
            return Integer.parseInt(getPreferences().getString(Keys.KEY_TCP_PORT, "5555"));
        } catch (NumberFormatException e) {
            return 5555;
        }
    }

    public static void setTcpPort(@Nullable Integer port) {
        if (port != null) {
            getPreferences().edit().putString(Keys.KEY_TCP_PORT, Integer.toString(port)).apply();
        } else {
            getPreferences().edit().remove(Keys.KEY_TCP_PORT).apply();
        }
        
    }

    public static boolean getLegacyPairing() {
        return getPreferences().getBoolean(Keys.KEY_LEGACY_PAIRING, false);
    }

    @AppCompatDelegate.NightMode
    public static int getNightMode() {
        int defValue = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        if (EnvironmentUtils.isWatch()) {
            defValue = AppCompatDelegate.MODE_NIGHT_YES;
        }
        return getPreferences().getInt(Keys.KEY_NIGHT_MODE, defValue);
    }

    /**
     * Whether the floating navigation bar stays visible while a page scrolls.
     *
     * Keep the full-size bar visible unless the user requests a compact bar while scrolling.
     */
    public static boolean getAlwaysShowNavigationBar() {
        return getPreferences().getBoolean(Keys.KEY_ALWAYS_SHOW_NAVIGATION_BAR, true);
    }

    public static void setAlwaysShowNavigationBar(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_ALWAYS_SHOW_NAVIGATION_BAR, enable).apply();
    }

    /**
     * Whether long lists show the floating button that returns them to the top.
     *
     * On by default, so existing installs keep the button after updating.
     */
    public static boolean getShowScrollToTop() {
        return getPreferences().getBoolean(Keys.KEY_SHOW_SCROLL_TO_TOP, true);
    }

    public static void setShowScrollToTop(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_SHOW_SCROLL_TO_TOP, enable).apply();
    }

    /**
     * Whether quick tiles refuse changes while the keyguard is up.
     *
     * Off by default, so an existing phone behaves the same after updating. The tiles still
     * read and show their state while locked; only the change is held back until the phone is
     * unlocked.
     */
    public static boolean getSecureQuickTiles() {
        return getPreferences().getBoolean(Keys.KEY_SECURE_QUICK_TILES, false);
    }

    public static void setSecureQuickTiles(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_SECURE_QUICK_TILES, enable).apply();
    }

    /**
     * Whether creating a grant has to be confirmed with the device's authentication.
     *
     * Off by default, so an existing phone behaves the same after updating. Revoking never asks.
     */
    public static boolean getRequireGrantAuthentication() {
        return getPreferences().getBoolean(Keys.KEY_REQUIRE_GRANT_AUTHENTICATION, false);
    }

    public static void setRequireGrantAuthentication(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_REQUIRE_GRANT_AUTHENTICATION, enable).apply();
    }

    public static boolean getUseDefaultPackageHandler() {
        return getPreferences().getBoolean(Keys.KEY_USE_DEFAULT_PACKAGE_HANDLER, false);
    }

    public static void setUseDefaultPackageHandler(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_USE_DEFAULT_PACKAGE_HANDLER, enable).apply();
    }

    public static boolean getUseDefaultHandlerForSplits() {
        return getPreferences().getBoolean(Keys.KEY_USE_DEFAULT_HANDLER_FOR_SPLITS, false);
    }

    public static void setUseDefaultHandlerForSplits(boolean enable) {
        getPreferences().edit().putBoolean(Keys.KEY_USE_DEFAULT_HANDLER_FOR_SPLITS, enable).apply();
    }

    /**
     * The language the user chose, as a BCP 47 tag, or [AppLocale.SYSTEM] to follow the device.
     *
     * What is stored is the tag and not a `Locale`, because the tag is what the framework per-app
     * locale takes on Android 13+, and because a tag is still meaningful for a language this build
     * has no resources for.
     */
    public static String getLanguageTag() {
        String tag = getPreferences().getString(Keys.KEY_LANGUAGE, null);
        return TextUtils.isEmpty(tag) ? AppLocale.SYSTEM : tag;
    }

    public static void setLanguageTag(String tag) {
        getPreferences().edit().putString(Keys.KEY_LANGUAGE, tag).apply();
    }

    public static Locale getLocale() {
        String tag = getLanguageTag();
        if (AppLocale.SYSTEM.equals(tag)) {
            return Locale.getDefault();
        }
        return Locale.forLanguageTag(tag);
    }

    public static int getUpdateMode() {
        return getPreferences().getInt(Keys.KEY_UPDATE_MODE, UpdateMode.STABLE);
    }

    /** The stored network mode tile cycle, as comma-separated mode names. */
    public static String getNetworkModeCycle() {
        return getPreferences().getString(
                Keys.KEY_NETWORK_MODE_CYCLE, "PREFERRED_5G,PREFERRED_4G");
    }

    public static void setNetworkModeCycle(String value) {
        getPreferences().edit().putString(Keys.KEY_NETWORK_MODE_CYCLE, value).apply();
    }

    /** The stored network mode target SIM value. */
    public static int getNetworkModeTargetSim() {
        return getPreferences().getInt(Keys.KEY_NETWORK_MODE_TARGET_SIM, 0);
    }

    public static void setNetworkModeTargetSim(int value) {
        getPreferences().edit().putInt(Keys.KEY_NETWORK_MODE_TARGET_SIM, value).apply();
    }

    public static boolean isDhizukuModeEnabled() {
        SharedPreferences p = getPreferences();
        return p != null && p.getBoolean(Keys.KEY_DHIZUKU_MODE, false);
    }

    public static void setDhizukuModeEnabled(boolean enable) {
        SharedPreferences p = getPreferences();
        if (p != null) p.edit().putBoolean(Keys.KEY_DHIZUKU_MODE, enable).apply();
    }

    public static boolean isDhizukuSharingUserDisabled() {
        SharedPreferences p = getPreferences();
        return p != null && p.getBoolean(Keys.KEY_DHIZUKU_SHARING_USER_DISABLED, false);
    }

    public static void setDhizukuSharingUserDisabled(boolean disabled) {
        SharedPreferences p = getPreferences();
        if (p != null) p.edit().putBoolean(Keys.KEY_DHIZUKU_SHARING_USER_DISABLED, disabled).apply();
    }

    public static boolean isDhizukuLimitedModeEnabled() {
        SharedPreferences p = getPreferences();
        return p != null && p.getBoolean(Keys.KEY_DHIZUKU_LIMITED_MODE, false);
    }

    public static void setDhizukuLimitedModeEnabled(boolean enable) {
        SharedPreferences p = getPreferences();
        if (p != null) p.edit().putBoolean(Keys.KEY_DHIZUKU_LIMITED_MODE, enable).apply();
    }

    /**
     * Freeze with device policy is on by default. When on and Shizuku-Next is the Device Owner or
     * Profile Owner, Suspend in app details suspends the app through device policy instead of the
     * Shizuku command.
     */
    public static boolean isDpmFreezeEnabled() {
        SharedPreferences p = getPreferences();
        return p == null || p.getBoolean(Keys.KEY_DPM_FREEZE_ENABLED, true);
    }

    public static void setDpmFreezeEnabled(boolean enable) {
        SharedPreferences p = getPreferences();
        if (p != null) p.edit().putBoolean(Keys.KEY_DPM_FREEZE_ENABLED, enable).apply();
    }

    @NonNull
    public static String getPerAppDisabledScopesSerialized() {
        SharedPreferences p = getPreferences();
        if (p == null) return "";
        String value = p.getString(Keys.KEY_PER_APP_DISABLED_SCOPES, "");
        return value != null ? value : "";
    }

    @NonNull
    public static Set<String> getAppDisabledScopes(@Nullable String packageName) {
        Set<String> result = new LinkedHashSet<>();
        if (packageName == null || packageName.isEmpty()) return result;
        String serialized = getPerAppDisabledScopesSerialized();
        if (serialized.isEmpty()) return result;
        String prefix = packageName + ":";
        for (String entry : serialized.split(";")) {
            String trimmed = entry.trim();
            if (!trimmed.startsWith(prefix)) continue;
            for (String scope : trimmed.substring(prefix.length()).split("\\|")) {
                String name = scope.trim();
                if (!name.isEmpty()) result.add(name);
            }
        }
        return result;
    }

    @NonNull
    public static String getShellAllowedPackagesSerialized() {
        SharedPreferences p = getPreferences();
        if (p == null) return "";
        String value = p.getString(Keys.KEY_SHELL_ALLOWED_PACKAGES, "");
        return value != null ? value : "";
    }

    public static boolean isShellAllowedForApp(@Nullable String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        for (String pkg : getShellAllowedPackagesSerialized().split(";")) {
            if (pkg.trim().equals(packageName)) return true;
        }
        return false;
    }

    /**
     * Stores an app's disabled scopes and whether it keeps shell in one edit. The allow list is
     * written first so a sync cannot see a tool scope off without the keep-shell flag.
     */
    public static void setAppScopeRules(@Nullable String packageName, @Nullable Set<String> disabledScopes, boolean keepShell) {
        if (packageName == null || packageName.isEmpty()) return;
        SharedPreferences p = getPreferences();
        if (p == null) return;

        Set<String> allowed = new LinkedHashSet<>();
        for (String pkg : getShellAllowedPackagesSerialized().split(";")) {
            String trimmed = pkg.trim();
            if (!trimmed.isEmpty()) allowed.add(trimmed);
        }
        boolean allowChanged = keepShell ? allowed.add(packageName) : allowed.remove(packageName);

        List<String> entries = new ArrayList<>();
        for (String entry : getPerAppDisabledScopesSerialized().split(";")) {
            String trimmed = entry.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith(packageName + ":")) {
                entries.add(trimmed);
            }
        }
        if (disabledScopes != null && !disabledScopes.isEmpty()) {
            entries.add(packageName + ":" + TextUtils.join("|", disabledScopes));
        }

        SharedPreferences.Editor editor = p.edit();
        if (allowChanged) {
            editor.putString(Keys.KEY_SHELL_ALLOWED_PACKAGES, TextUtils.join(";", allowed));
        }
        editor.putString(Keys.KEY_PER_APP_DISABLED_SCOPES, TextUtils.join(";", entries));
        editor.apply();

        moe.shizuku.manager.authorization.ApiScopes.INSTANCE.scheduleSync();
    }
}
