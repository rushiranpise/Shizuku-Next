package rikka.shizuku.server;

public class ServerConstants {

    public static final int MANAGER_APP_NOT_FOUND = 50;

    public static final String PERMISSION = "moe.shizuku.manager.permission.API_V23";

    /**
     * The action the manager's permission prompt answers, as [managerPackage] is installed.
     *
     * This used to be built from the package the manager was *built* with, which is the same
     * string only while the app runs under its original name. Stealth mode renames the package,
     * and the manifest rewrite covers the activity's action along with everything else - so a
     * hidden copy declares its own name + ".intent.action.REQUEST_PERMISSION" while the server
     * went on asking for the original spelling. The intent named a package that is installed and
     * an action nothing there answers, which is a request that reaches nobody: the app asking for
     * permission is left waiting with no prompt to answer it.
     *
     * The server knows the manager's package as it is now - it reads it off the APK it was started
     * from, see [ShizukuService.MANAGER_APPLICATION_ID] - so the request is built from that rather
     * than from moe.shizuku.server.BuildConfig.MANAGER_APPLICATION_ID.
     */
    public static String requestPermissionAction(String managerPackage) {
        return managerPackage + ".intent.action.REQUEST_PERMISSION";
    }

    public static final int BINDER_TRANSACTION_getApplications = 10001;
    public static final int BINDER_TRANSACTION_getClientProcesses = 10002;
    public static final int BINDER_TRANSACTION_stopClientProcess = 10003;
    /** Raw DevicePolicyManager binder, manager app only. */
    public static final int BINDER_TRANSACTION_getDhizukuBinder = 10004;
    /** Per-app API scope rules, stored by the manager and applied by the server. */
    public static final int BINDER_TRANSACTION_getScopeRules = 10005;
    public static final int BINDER_TRANSACTION_setScopeRules = 10006;

    public static final String KEY_CLIENT_PROCESS_UID = "client_process_uid";
    public static final String KEY_CLIENT_PROCESS_PID = "client_process_pid";
    public static final String KEY_CLIENT_PROCESS_PACKAGE = "client_process_package";
    public static final String KEY_CLIENT_PROCESS_API_VERSION = "client_process_api_version";
    public static final String KEY_CLIENT_PROCESS_ALLOWED = "client_process_allowed";
}
