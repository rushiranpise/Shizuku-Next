package moe.shizuku.manager.dhizuku;

import android.content.ComponentName;
import android.os.IBinder;

// Internal link between the manager process and the :dhizuku_user_service process.
// Not exported; only this app can bind it.
interface IUserServiceHost {
    IBinder startService(in ComponentName component);

    void stopService(in ComponentName component);

    void quit();
}
