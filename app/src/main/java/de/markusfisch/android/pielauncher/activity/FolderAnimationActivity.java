package de.markusfisch.android.pielauncher.activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Window;
import android.widget.TextView;

import java.util.Locale;

import de.markusfisch.android.pielauncher.R;
import de.markusfisch.android.pielauncher.app.PieLauncherApp;
import de.markusfisch.android.pielauncher.graphics.BackgroundBlur;
import de.markusfisch.android.pielauncher.graphics.ToolbarBackground;
import de.markusfisch.android.pielauncher.preference.Preferences;
import de.markusfisch.android.pielauncher.view.SystemBars;
import de.markusfisch.android.pielauncher.widget.ScrollWithListenerView;
import de.markusfisch.android.pielauncher.widget.SliderPreference;
import de.markusfisch.android.pielauncher.widget.SwitchPreference;

public class FolderAnimationActivity extends Activity {
	private static final float REVS_MIN = 0.5f;
	private static final float REVS_STEP = 0.1f;
	private static final int REVS_MAX = 95;
	private static final float CURVE_MIN = 0.5f;
	private static final float CURVE_STEP = 0.1f;
	private static final int CURVE_MAX = 75;
	private static final float HZ_MIN = 0.1f;
	private static final float HZ_STEP = 0.05f;
	private static final int HZ_MAX = 58;
	private static final int DEPTH_MAX = 100;
	private static final float SCALE_MIN = 1f;
	private static final float SCALE_STEP = 0.05f;
	private static final int SCALE_MAX = 36;

	public static void start(Context context) {
		context.startActivity(new Intent(context, FolderAnimationActivity.class));
	}

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		setContentView(R.layout.activity_folder_animation);
		Preferences prefs = PieLauncherApp.getPrefs(this);
		BackgroundBlur.setBlurRadius(getWindow(), prefs.getBackgroundBlurRadius());
		ToolbarBackground toolbarBackground = new ToolbarBackground(getResources());
		TextView toolbar = findViewById(R.id.toolbar);
		toolbar.setOnClickListener(v -> finish());

		bindRevs(prefs);
		bindCurve(prefs);
		bindRate(prefs);
		bindDepth(prefs);
		bindWave(prefs);
		bindScale(prefs);
		bindVisible(prefs);
		bindSwitch(R.id.folder_fisheye, prefs.folderFisheye(), prefs::setFolderFisheye);
		bindSwitch(R.id.folder_glow, prefs.folderGlow(), prefs::setFolderGlow);
		bindSwitch(R.id.folder_trail, prefs.folderTrail(), prefs::setFolderTrail);
		bindSwitch(R.id.folder_frosted, prefs.folderFrosted(), prefs::setFolderFrosted);
		bindSwitch(R.id.folder_haptic_tick, prefs.folderHapticTick(),
				prefs::setFolderHapticTick);
		bindSwitch(R.id.folder_ease_out, prefs.folderEaseOut(), prefs::setFolderEaseOut);

		Window window = getWindow();
		ScrollWithListenerView scrollView = findViewById(R.id.content);
		scrollView.setOnScrollPositionListener((int y, boolean scrollable) -> {
			toolbar.setBackgroundColor(toolbarBackground.getColorForY(y));
			SystemBars.setNavigationBarColor(window,
					scrollable ? toolbarBackground.backgroundColor : 0);
		});
		SystemBars.addPaddingFromWindowInsets(toolbar, scrollView);
		SystemBars.setTransparentSystemBars(window);
	}

	private void bindRevs(Preferences prefs) {
		slider(R.id.folder_base_speed, REVS_MAX,
				steps(prefs.folderBaseRevs(), REVS_MIN, REVS_STEP),
				progress -> String.format(Locale.getDefault(), "%.1f %s",
						value(progress, REVS_MIN, REVS_STEP),
						getString(R.string.folder_unit_revs)),
				progress -> prefs.setFolderBaseRevs(
						value(progress, REVS_MIN, REVS_STEP)));
	}

	private void bindCurve(Preferences prefs) {
		slider(R.id.folder_curve, CURVE_MAX,
				steps(prefs.folderCurveK(), CURVE_MIN, CURVE_STEP),
				progress -> String.format(Locale.getDefault(), "%.1f",
						value(progress, CURVE_MIN, CURVE_STEP)),
				progress -> prefs.setFolderCurveK(
						value(progress, CURVE_MIN, CURVE_STEP)));
	}

	private void bindRate(Preferences prefs) {
		slider(R.id.folder_lfo_rate, HZ_MAX,
				steps(prefs.folderLfoHz(), HZ_MIN, HZ_STEP),
				progress -> String.format(Locale.getDefault(), "%.2f Hz",
						value(progress, HZ_MIN, HZ_STEP)),
				progress -> prefs.setFolderLfoHz(value(progress, HZ_MIN, HZ_STEP)));
	}

	private void bindDepth(Preferences prefs) {
		slider(R.id.folder_lfo_depth, DEPTH_MAX,
				Math.round(prefs.folderLfoDepthMax() * DEPTH_MAX),
				progress -> progress + "%",
				progress -> prefs.setFolderLfoDepthMax(progress / (float) DEPTH_MAX));
	}

	private void bindWave(Preferences prefs) {
		int[] names = new int[]{
				R.string.folder_lfo_sine,
				R.string.folder_lfo_triangle,
				R.string.folder_lfo_smooth_random
		};
		slider(R.id.folder_lfo_wave, names.length - 1, prefs.folderLfoWave(),
				progress -> getString(names[clamp(progress, 0, names.length - 1)]),
				prefs::setFolderLfoWave);
	}

	private void bindScale(Preferences prefs) {
		slider(R.id.folder_bubble_scale, SCALE_MAX,
				steps(prefs.folderBubbleScaleMax(), SCALE_MIN, SCALE_STEP),
				progress -> String.format(Locale.getDefault(), "%.2f×",
						value(progress, SCALE_MIN, SCALE_STEP)),
				progress -> prefs.setFolderBubbleScaleMax(
						value(progress, SCALE_MIN, SCALE_STEP)));
	}

	private void bindVisible(Preferences prefs) {
		slider(R.id.folder_max_visible, 2, prefs.folderMaxVisible() - 3,
				progress -> String.valueOf(progress + 3),
				progress -> prefs.setFolderMaxVisible(progress + 3));
	}

	private void slider(int id, int max, int progress,
			SliderPreference.Formatter formatter, SliderPreference.Listener listener) {
		SliderPreference view = findViewById(id);
		view.bind(max, progress, formatter, listener);
	}

	private void bindSwitch(int id, boolean checked, SwitchPreference.Listener listener) {
		SwitchPreference view = findViewById(id);
		view.bind(checked, listener);
	}

	private static int steps(float value, float min, float step) {
		return Math.round((value - min) / step);
	}

	private static float value(int progress, float min, float step) {
		return min + progress * step;
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}
}
