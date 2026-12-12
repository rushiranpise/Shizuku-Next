package moe.shizuku.starter;

import android.content.IContentProvider;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.util.Pair;

import java.util.Locale;

import moe.shizuku.api.BinderContainer;
import moe.shizuku.starter.util.IContentProviderCompat;
import rikka.hidden.compat.ActivityManagerApis;
import rikka.shizuku.ShizukuApiConstants;
import rikka.shizuku.starter.BuildConfig;
import rikka.shizuku.server.UserService;

public class ServiceStarter {

    private static final String TAG = "ShizukuServiceStarter";

    private static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";

    /** How many times to look for the manager's provider before giving up on the start. */
    private static final int PROVIDER_ATTEMPTS = 5;
    private static final long PROVIDER_RETRY_DELAY_MS = 200L;

    /**
     * The compiler filter only. A JDWP provider needs a client library that Android 17's art
     * APEX does not ship for this process, and the runtime aborts before the service starts;
     * the hidden APIs need --debuggable, not a listening debugger socket. The option arrived
     * with Android 9, so older runtimes get the marking alone.
     */
    public static final String DEBUG_ARGS =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? "-Xcompiler-option --debuggable -XjdwpProvider:none"
                    : "-Xcompiler-option --debuggable";

    private static final String USER_SERVICE_CMD_FORMAT = "(CLASSPATH='%s' %s%s /system/bin " +
            "--nice-name='%s' moe.shizuku.starter.ServiceStarter " +
            "--manager='%s' --token='%s' --package='%s' --class='%s' --uid=%d%s)&";

    // DeathRecipient will automatically be unlinked when all references to the
    // binder is dropped, so we hold the reference here.
    @SuppressWarnings("FieldCanBeLocal")
    private static IBinder shizukuBinder;

    private static String escapeSingleQuotes(String value) {
        if (value == null) return "";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\0' || c == '\n' || c == '\r') {
                throw new IllegalArgumentException("Control character in UserService argument");
            }
        }
        return value.replace("'", "'\\''");
    }

    public static String commandForUserService(String appProcess, String managerApkPath, String managerPackageName, String token, String packageName, String classname, String processNameSuffix, int callingUid, boolean debug) {
        String processName = String.format("%s:%s", packageName, processNameSuffix);
        return String.format(Locale.ENGLISH, USER_SERVICE_CMD_FORMAT,
                escapeSingleQuotes(managerApkPath),
                appProcess,
                debug ? (" " + DEBUG_ARGS) : "",
                escapeSingleQuotes(processName),
                escapeSingleQuotes(managerPackageName),
                escapeSingleQuotes(token),
                escapeSingleQuotes(packageName),
                escapeSingleQuotes(classname),
                callingUid,
                debug ? (" --debug-name='" + escapeSingleQuotes(processName) + "'") : "");
    }

    private static String managerPackageName = BuildConfig.MANAGER_APPLICATION_ID;

    public static void main(String[] args) {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }

        for (String arg : args) {
            if (arg.startsWith("--manager=")) {
                managerPackageName = arg.substring("--manager=".length());
            }
        }

        IBinder service;
        String token;

        UserService.setTag(TAG);
        Pair<IBinder, String> result = UserService.create(args);

        if (result == null) {
            System.exit(1);
            return;
        }

        service = result.first;
        token = result.second;

        if (!sendBinder(service, token)) {
            System.exit(1);
        }

        Looper.loop();
        System.exit(0);

        Log.i(TAG, "service exited");
    }

    private static boolean sendBinder(IBinder binder, String token) {
        return sendBinder(binder, token, true);
    }

    private static boolean sendBinder(IBinder binder, String token, boolean retry) {
        String name = managerPackageName + ".shizuku";
        int userId = 0;
        IContentProvider provider = null;

        try {
            // A null provider usually means the manager has not published it yet rather
            // than that it is gone: the app is started by the same broadcast that starts
            // this process, so the two race. Give it a few tries instead of failing a
            // start that would have worked a moment later (upstream RikkaApps/Shizuku
            // pull 1220).
            for (int attempt = 1; attempt <= PROVIDER_ATTEMPTS && provider == null; attempt++) {
                provider = ActivityManagerApis.getContentProviderExternal(name, userId, null, name);
                if (provider == null) {
                    Log.w(TAG, String.format("provider is null %s %d, attempt %d", name, userId, attempt));
                    Thread.sleep(PROVIDER_RETRY_DELAY_MS);
                }
            }
            if (provider == null) {
                Log.e(TAG, String.format("provider is null %s %d", name, userId));
                return false;
            }
            if (!provider.asBinder().pingBinder()) {
                Log.e(TAG, String.format("provider is dead %s %d", name, userId));

                if (retry) {
                    // For unknown reason, sometimes this could happens
                    // Kill Shizuku app and try again could work
                    ActivityManagerApis.forceStopPackageNoThrow(managerPackageName, userId);
                    Log.e(TAG, String.format("kill %s in user %d and try again", managerPackageName, userId));
                    Thread.sleep(1000);
                    return sendBinder(binder, token, false);
                }
                return false;
            }

            if (!retry) {
                Log.e(TAG, "retry works");
            }

            Bundle extra = new Bundle();
            extra.putParcelable(EXTRA_BINDER, new BinderContainer(binder));
            extra.putString(ShizukuApiConstants.USER_SERVICE_ARG_TOKEN, token);

            Bundle reply = IContentProviderCompat.call(provider, null, null, name, "sendUserService", null, extra);

            if (reply != null) {
                reply.setClassLoader(BinderContainer.class.getClassLoader());

                Log.i(TAG, String.format("send binder to %s in user %d", managerPackageName, userId));
                BinderContainer container = reply.getParcelable(EXTRA_BINDER);

                if (container != null && container.binder != null && container.binder.pingBinder()) {
                    shizukuBinder = container.binder;
                    shizukuBinder.linkToDeath(() -> {
                        Log.i(TAG, "exiting...");
                        System.exit(0);
                    }, 0);
                    return true;
                } else {
                    Log.w(TAG, "server binder not received");
                }
            }

            return false;
        } catch (Throwable tr) {
            Log.e(TAG, String.format("failed send binder to %s in user %d", managerPackageName, userId), tr);
            return false;
        } finally {
            if (provider != null) {
                try {
                    ActivityManagerApis.removeContentProviderExternal(name, null);
                } catch (Throwable tr) {
                    Log.w(TAG, "removeContentProviderExternal", tr);
                }
            }
        }
    }
}
