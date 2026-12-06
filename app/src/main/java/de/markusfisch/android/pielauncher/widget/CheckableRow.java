package de.markusfisch.android.pielauncher.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.CheckBox;
import android.widget.Checkable;
import android.widget.RelativeLayout;

import de.markusfisch.android.pielauncher.R;

public class CheckableRow extends RelativeLayout implements Checkable {
	private CheckBox checkBox;
	private boolean checked;

	public CheckableRow(Context context) {
		super(context);
	}

	public CheckableRow(Context context, AttributeSet attrs) {
		super(context, attrs);
	}

	public CheckableRow(Context context, AttributeSet attrs, int defStyleAttr) {
		super(context, attrs, defStyleAttr);
	}

	@Override
	protected void onFinishInflate() {
		super.onFinishInflate();
		checkBox = findViewById(R.id.checkbox);
		if (checkBox != null) {
			checkBox.setChecked(checked);
		}
	}

	@Override
	public void setChecked(boolean checked) {
		this.checked = checked;
		if (checkBox == null) {
			checkBox = findViewById(R.id.checkbox);
		}
		if (checkBox != null) {
			checkBox.setChecked(checked);
		}
	}

	@Override
	public boolean isChecked() {
		return checked;
	}

	@Override
	public void toggle() {
		setChecked(!checked);
	}
}
