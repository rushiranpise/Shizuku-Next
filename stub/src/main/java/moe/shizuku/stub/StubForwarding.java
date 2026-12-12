package moe.shizuku.stub;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import java.util.Arrays;
import java.util.List;

/**
 * What the stub that holds the original package name does with a request addressed to it.
 *
 * While the app is hidden, the clients that name it by the package it was installed as before -
 * rish exported then, automation written while it was visible - reach this stub instead of the
 * copy. The stub cannot answer them itself and must not pretend to: the server hands the binder to
 * the manager it was started for, and this package is not it, so a stub claiming it has a binder
 * would be lying to every one of those clients.
 *
 * What it can do is pass the request on to the copy. That is enough, because the
 * caller's own binder travels inside the request: the copy answers the caller directly, and the
 * answer never comes back through this process. The copy also sends its own APK path, so a shell
 * started from an old rish export still loads the shell classes out of the app that is installed.
 */
public final class StubForwarding {

    public static final String TAG = "ShizukuStub";

    /**
     * Which package to pass requests to. Written into the stub's manifest when the stub is built,
     * so it names the copy this stub was made for.
     */
    public static final String TARGET_META_DATA = "moe.shizuku.stub.target";

    private StubForwarding() {
    }

    /** The package to pass a request to, or null when this is the app itself. */
    public static String target(Context context) {
        try {
            ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA);
            if (info == null || info.metaData == null) return null;

            String declared = info.metaData.getString(TARGET_META_DATA);

            // A stub only ever exists to hold a name other than the app's own, so a target that is
            // this very package means the manifest was not generated and there is nothing to pass
            // anything to. Forwarding to itself would be a request that goes round and round.
            if (declared == null || declared.equals(context.getPackageName())) return null;

            return declared;
        } catch (Throwable tr) {
            Log.w(TAG, "Could not read the package this stub forwards to", tr);
            return null;
        }
    }

    /** The request for the binder, and the two names its answer's address travels under. */
    private static final String REQUEST_BINDER = "rikka.shizuku.intent.action.REQUEST_BINDER";
    private static final String EXTRA_DATA = "data";
    private static final String EXTRA_BINDER = "binder";

    /** What automation may ask of the copy, after the package name in front of it. */
    private static final List<String> AUTOMATION = Arrays.asList(
            "START", "STOP", "WATCHDOG_ON", "WATCHDOG_OFF", "WATCHDOG_TOGGLE", "WATCHDOG_STATUS");
    private static final String EXTRA_AUTH = "auth";

    /**
     * A request as the copy has to receive it: built here, not copied from what arrived.
     *
     * Every component of the stub is open to every app, and what it sends on is sent by the stub.
     * Passing a stranger's request along whole would lend them that - its address, its flags, and
     * the permissions on whatever it points at - so each request carries over only the parts it is
     * known to have.
     *
     * Building it also leaves out the component. The platform hands a request to a manifest receiver
     * that is not running yet by starting the process and delivering it with the component filled
     * in, and an explicit component outranks the package: a request forwarded with it still on
     * arrived back at this same receiver, which forwarded it again, while the caller timed out.
     */
    private static Intent request(String action, String target) {
        return new Intent(action)
                .setPackage(target)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
    }

    /** The binder request in [intent] addressed to the copy, or null when it is not one. */
    public static Intent binderRequest(Intent intent, String target) {
        if (intent == null || !REQUEST_BINDER.equals(intent.getAction())) return null;

        try {
            Bundle data = intent.getBundleExtra(EXTRA_DATA);
            IBinder binder = data == null ? null : data.getBinder(EXTRA_BINDER);
            if (binder == null) return null;

            Bundle forwarded = new Bundle();
            forwarded.putBinder(EXTRA_BINDER, binder);
            return request(REQUEST_BINDER, target).putExtra(EXTRA_DATA, forwarded);
        } catch (RuntimeException e) {
            // Extras of a class this process does not have throw when anything is read out of them.
            Log.w(TAG, "Not a readable binder request", e);
            return null;
        }
    }

    /** The automation request in [intent] addressed to the copy, or null when it is not one. */
    public static Intent automationRequest(Intent intent, String ownPackage, String target) {
        String translated = translatedAction(intent.getAction(), ownPackage, target);
        if (translated == null) return null;

        Intent forwarded = request(translated, target);
        try {
            String auth = intent.getStringExtra(EXTRA_AUTH);
            if (auth != null) forwarded.putExtra(EXTRA_AUTH, auth);
        } catch (RuntimeException e) {
            Log.w(TAG, "Not readable extras", e);
        }
        return forwarded;
    }

    /**
     * An automation action as the copy answers it, or null when it is not addressed to this stub.
     *
     * Automation written while Shizuku was visible says `moe.shizuku.privileged.api.START`, and the
     * copy compares what it receives against its own package name - so a request passed on as it
     * stands is one the copy reads and then ignores. Only the leading package name is translated,
     * and only in front of an action the copy is known to have.
     *
     * This is the rule the manifest rewrite applies when a copy is built, applied here to the other
     * end of the same problem - a name written into an action instead of into a package.
     */
    public static String translatedAction(String action, String ownPackage, String target) {
        if (action == null || !action.startsWith(ownPackage + ".")) return null;

        String name = action.substring(ownPackage.length() + 1);
        return AUTOMATION.contains(name) ? target + "." + name : null;
    }
}
