package com.cyclebell.app.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import com.cyclebell.app.R;

/**
 * 透明代理页：只负责拉起系统文件选择器，选中 .txt 备份后交给 BackupManager 解析并弹恢复确认。
 * 放在独立 Activity 里，6 个主画面都不必覆写 onActivityResult。
 */
public class BackupRestoreActivity extends Activity {

    private static final int REQ_PICK = 9001;
    /** 外部可直接传入备份文件 Uri，跳过文件选择器 */
    public static final String EXTRA_BACKUP_URI = "extra_backup_uri";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri direct = getIntent().getParcelableExtra(EXTRA_BACKUP_URI);
        if (direct != null) {
            BackupManager.handleRestoreUri(this, direct);
            return;
        }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain");
        try {
            startActivityForResult(pick, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, R.string.backup_no_app, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            BackupManager.handleRestoreUri(this, data.getData());
        } else {
            finish();
        }
    }
}
