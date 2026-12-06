package de.markusfisch.android.pielauncher.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import de.markusfisch.android.pielauncher.R;

public class SwitchPreference extends LinearLayout {
	public interface Listener {
		void onChecked(boolean checked);
	}

	private final InlineSwitch toggle;

	private Listener listener;

	public SwitchPreference(Context context) {
		this(context, null);
	}

	public SwitchPreference(Context context, AttributeSet attrs) {
		super(context, attrs);
		setOrientation(HORIZONTAL);
		setGravity(Gravity.CENTER_VERTICAL);
		setBackgroundResource(R.drawable.bottom_border);
		int pad = dp(16);
		setPadding(pad, dp(12), pad, dp(12));
		setMinimumHeight(dp(48));
		setClickable(true);

		TextView title = new TextView(context);
		title.setTextColor(getResources().getColor(R.color.text_color_preference));
		title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
		title.setText(readText(context, attrs));
		addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

		toggle = new InlineSwitch(context);
		toggle.setClickable(false);
		toggle.setOnCheckedChangeListener(checked -> {
			if (listener != null) {
				listener.onChecked(checked);
			}
		});
		setOnClickListener(v -> toggle.toggle());
		LayoutParams params = new LayoutParams(
				LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
		params.leftMargin = dp(12);
		addView(toggle, params);
	}

	public void bind(boolean checked, Listener listener) {
		this.listener = listener;
		toggle.setChecked(checked, false);
	}

	private int dp(int value) {
		return Math.round(value * getResources().getDisplayMetrics().density);
	}

	private static CharSequence readText(Context context, AttributeSet attrs) {
		if (attrs == null) {
			return "";
		}
		TypedArray array = context.obtainStyledAttributes(attrs,
				new int[]{android.R.attr.text});
		CharSequence text = array.getText(0);
		array.recycle();
		return text == null ? "" : text;
	}
}
