package kr.javajoa.tvinstallcheck;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class InstallerActivity extends Activity {
    private OfficialInstaller probe;
    private TextView result;
    private Button run;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (state, key) -> refresh();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        probe = new OfficialInstaller(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xff151515);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int margin = Math.round(32 * getResources().getDisplayMetrics().density);
        panel.setPadding(margin, margin, margin, margin);
        scroll.addView(panel);

        panel.addView(label("GenieBreaker 설치 프로그램", 28));
        run = new Button(this);
        run.setText("최신 버전 설치");
        run.setOnClickListener(view -> install());
        panel.addView(run);
        result = label("", 18);
        panel.addView(result);
        setContentView(scroll);
        run.requestFocus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        probe.state.registerOnSharedPreferenceChangeListener(listener);
        refresh();
    }

    @Override
    protected void onStop() {
        probe.state.unregisterOnSharedPreferenceChangeListener(listener);
        super.onStop();
    }

    private void install() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            showResult("이 앱에 ‘알 수 없는 앱 설치’를 허용한 뒤 돌아와서 다시 선택하세요.");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", getPackageName(), null)));
            } catch (ActivityNotFoundException | SecurityException error) {
                showResult("TV 설정의 보안 메뉴에서 이 앱의 외부 앱 설치 허용 항목을 확인하세요.");
                try {
                    startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    showResult("TV 설정을 직접 열어 이 앱의 외부 앱 설치 허용 항목을 확인하세요.");
                }
            }
            return;
        }
        probe.begin();
    }

    private void showResult(String message) {
        probe.state.edit().putString("result", message).apply();
    }

    private void refresh() {
        run.setEnabled(!probe.busy());
        result.setText(probe.state.getString("result", "최신 버전을 내려받아 Android 설치 화면을 엽니다."));
    }

    private TextView label(String value, int size) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(Color.WHITE);
        return label;
    }
}
