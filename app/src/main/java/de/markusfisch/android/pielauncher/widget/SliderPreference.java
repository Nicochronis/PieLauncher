package de.markusfisch.android.pielauncher.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import de.markusfisch.android.pielauncher.R;

public class SliderPreference extends LinearLayout {
	public interface Formatter {
		String format(int progress);
	}

	public interface Listener {
		void onChanged(int progress);
	}

	private final TextView valueView;
	private final SeekBar seekBar;

	private Formatter formatter;
	private Listener listener;

	public SliderPreference(Context context) {
		this(context, null);
	}

	public SliderPreference(Context context, AttributeSet attrs) {
		super(context, attrs);
		setOrientation(VERTICAL);
		setBackgroundResource(R.drawable.bottom_border);
		int pad = dp(16);
		setPadding(pad, pad, pad, dp(8));

		LinearLayout header = new LinearLayout(context);
		header.setOrientation(HORIZONTAL);
		header.setGravity(Gravity.CENTER_VERTICAL);

		TextView title = new TextView(context);
		title.setTextColor(getResources().getColor(R.color.text_color_preference));
		title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
		title.setText(readText(context, attrs));
		header.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

		valueView = new TextView(context);
		valueView.setTextColor(getResources().getColor(R.color.text_color));
		valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
		valueView.setTypeface(Typeface.DEFAULT_BOLD);
		valueView.setPadding(dp(12), 0, 0, 0);
		header.addView(valueView, new LayoutParams(
				LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
		addView(header, new LayoutParams(
				LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

		seekBar = new SeekBar(context);
		LayoutParams bar = new LayoutParams(
				LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
		bar.topMargin = dp(4);
		addView(seekBar, bar);
	}

	public void bind(int max, int progress, Formatter formatter, Listener listener) {
		this.formatter = formatter;
		this.listener = listener;
		int clamped = Math.max(0, Math.min(max, progress));
		seekBar.setMax(max);
		seekBar.setProgress(clamped);
		valueView.setText(formatter.format(clamped));
		seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override
			public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
				if (SliderPreference.this.formatter != null) {
					valueView.setText(SliderPreference.this.formatter.format(value));
				}
				if (fromUser && SliderPreference.this.listener != null) {
					SliderPreference.this.listener.onChanged(value);
				}
			}

			@Override
			public void onStartTrackingTouch(SeekBar bar) {
			}

			@Override
			public void onStopTrackingTouch(SeekBar bar) {
			}
		});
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
