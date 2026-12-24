package com.example.newbiechen.ireader.ui.activity;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;

import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.widget.Toast;

import com.example.newbiechen.ireader.R;
import com.example.newbiechen.ireader.model.bean.CollBookBean;
import com.example.newbiechen.ireader.model.local.BookRepository;
import com.example.newbiechen.ireader.ui.base.BaseTabActivity;
import com.example.newbiechen.ireader.ui.fragment.BookShelfFragment;
import com.example.newbiechen.ireader.ui.fragment.DownloadFragment;
import com.example.newbiechen.ireader.utils.Constant;
import com.example.newbiechen.ireader.utils.MD5Utils;
import com.example.newbiechen.ireader.utils.StringUtils;
import com.example.newbiechen.ireader.utils.ToastUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;

/**
 * 首页（阶段 1）：
 *  - 单入口书架 + 「下载」页
 *  - SAF 导入本地书（txt / epub / pdf），复制进 App 私有目录后进书架
 *  - 不再有任何在线入口
 */
public class MainActivity extends BaseTabActivity {
    private static final int REQUEST_PICK_BOOK = 595959;

    @Override
    protected int getContentId() {
        return R.layout.activity_base_tab;
    }

    @Override
    protected void setUpToolbar(Toolbar toolbar) {
        super.setUpToolbar(toolbar);
        toolbar.setLogo(R.mipmap.logo);
        getSupportActionBar().setDisplayHomeAsUpEnabled(false);
        getSupportActionBar().setTitle("");
    }

    @Override
    protected List<Fragment> createTabFragments() {
        return Arrays.asList(new BookShelfFragment(), new DownloadFragment());
    }

    @Override
    protected List<String> createTabTitles() {
        return Arrays.asList("书架", "下载");
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.menu_main, menu);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_scan_local_book) {
            pickBook();
            return true;
        }
        if (id == R.id.action_settings) {
            startActivity(new Intent(this, MoreSettingActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** SAF 选书（可多选；txt / epub / pdf） */
    private void pickBook() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_PICK_BOOK);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_BOOK || resultCode != RESULT_OK || data == null) {
            return;
        }
        CollBookBean lastBook = null;
        String lastName = null;
        if (data.getClipData() != null) {
            int count = data.getClipData().getItemCount();
            for (int i = 0; i < count; ++i) {
                // 回炉单小问题 2：多选导入只打开最后一本，避免连开 N 个阅读页
                lastBook = importBook(data.getClipData().getItemAt(i).getUri());
                if (lastBook != null) lastName = lastBook.getTitle();
            }
        } else if (data.getData() != null) {
            lastBook = importBook(data.getData());
            if (lastBook != null) lastName = lastBook.getTitle();
        }
        // 导入完只打开最后一本（其余已在书架）
        if (lastBook != null) {
            openBook(lastBook, lastName);
        } else {
            ToastUtils.show("没有可导入的文件");
        }
    }

    /** 导入一本书：持久授权 → 复制进私有目录 → 入书架 → 打开 */
    private CollBookBean importBook(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            ToastUtils.show("无法获取文件访问权限");
            return null;
        }

        String displayName = queryDisplayName(uri);
        if (displayName == null || displayName.isEmpty()) {
            ToastUtils.show("无法识别文件");
            return null;
        }

        String bookId = MD5Utils.strToMd5By16(uri.toString() + displayName);
        if (BookRepository.getInstance().getCollBook(bookId) != null) {
            ToastUtils.show("《" + displayName + "》已在书架中");
            return null;
        }

        File dir = new File(Constant.BOOK_CACHE_PATH + bookId);
        if (!dir.exists() && !dir.mkdirs()) {
            ToastUtils.show("创建目录失败");
            return null;
        }
        File target = new File(dir, displayName);
        if (!copyUriToFile(uri, target)) {
            ToastUtils.show("复制文件失败");
            return null;
        }

        CollBookBean bean = new CollBookBean();
        bean.set_id(bookId);
        bean.setTitle(stripExtension(displayName));
        bean.setAuthor("");
        bean.setShortIntro("");
        bean.setCover(target.getAbsolutePath());
        bean.setLocal(true);
        bean.setLastChapter("开始阅读");
        bean.setUpdated(StringUtils.dateConvert(
                target.lastModified(), Constant.FORMAT_BOOK_DATE));
        bean.setLastRead(StringUtils.dateConvert(
                System.currentTimeMillis(), Constant.FORMAT_BOOK_DATE));
        BookRepository.getInstance().saveCollBook(bean);
        return bean;
    }

    private String queryDisplayName(Uri uri) {
        android.database.Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    return cursor.getString(idx);
                }
            }
        } finally {
            if (cursor != null) cursor.close();
        }
        return uri.getLastPathSegment();
    }

    private boolean copyUriToFile(Uri uri, File target) {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = getContentResolver().openInputStream(uri);
            out = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            out.flush();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    private String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** 按扩展名路由到对应阅读页 */
    private void openBook(CollBookBean bean, String displayName) {
        String lower = displayName.toLowerCase();
        if (lower.endsWith(".txt")) {
            ReadActivity.startActivity(this, bean, true);
        } else if (lower.endsWith(".epub")) {
            EpubReadActivity.startActivity(this, bean);
        } else if (lower.endsWith(".pdf")) {
            PdfReadActivity.startActivity(this, bean);
        } else {
            ToastUtils.show("暂不支持的文件格式");
        }
    }
}
