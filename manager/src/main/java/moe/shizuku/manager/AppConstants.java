package moe.shizuku.manager;

public class AppConstants {

    public static final String TAG = "ShizukuManager";

    public static final String NOTIFICATION_CHANNEL_STATUS = "starter";
    public static final String NOTIFICATION_CHANNEL_WORK = "work";
    public static final int NOTIFICATION_ID_STATUS = 1;
    public static final int NOTIFICATION_ID_WORK = 2;

    private static final String PACKAGE = "moe.shizuku.manager";
    public static final String EXTRA = PACKAGE + ".extra";

    // Previously declared on HomeActivity; kept so existing intents keep working.
    public static final String EXTRA_SHOW_PAIRING_DIALOG = "show_pairing_dialog";
    public static final String EXTRA_START_METHOD = "start_method";
    public static final String EXTRA_OPEN_SHELL = "open_shell";
    public static final String EXTRA_OPEN_PRIVATE_DNS = "open_private_dns";
}
