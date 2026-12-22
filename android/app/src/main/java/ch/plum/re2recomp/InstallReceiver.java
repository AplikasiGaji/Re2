package ch.plum.re2recomp;

import android.content.*;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Shows Android's install confirmation, or why the install failed. */
public class InstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(c, "Pemasangan gagal: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                    Toast.LENGTH_LONG).show();
        }
    }
}
