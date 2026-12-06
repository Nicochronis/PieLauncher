package de.markusfisch.android.pielauncher.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class InlineSwitch extends View {
	public interface OnCheckedChangeListener {
		void onCheckedChanged(boolean checked);
	}

	private static final int TRACK_OFF = 0x33ffffff;
	private static final int TRACK_ON = 0xff7f9cff;
	private static final int THUMB = 0xffffffff;

	private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final RectF rect = new RectF();

	private boolean checked;
	private OnCheckedChangeListener listener;

	public InlineSwitch(Context context) {
		super(context);
	}

	public InlineSwitch(Context context, AttributeSet attrs) {
		super(context, attrs);
	}

	public boolean isChecked() {
		return checked;
	}

	public void setOnCheckedChangeListener(OnCheckedChangeListener listener) {
		this.listener = listener;
	}

	public void setChecked(boolean checked, boolean notify) {
		if (this.checked == checked) {
			return;
		}
		this.checked = checked;
		invalidate();
		if (notify && listener != null) {
			listener.onCheckedChanged(checked);
		}
	}

	public void toggle() {
		setChecked(!checked, true);
	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
		float density = getResources().getDisplayMetrics().density;
		setMeasuredDimension(Math.round(52f * density), Math.round(32f * density));
	}

	@Override
	protected void onDraw(Canvas canvas) {
		float width = getWidth();
		float height = getHeight();
		float trackHeight = height * 0.62f;
		float top = (height - trackHeight) * 0.5f;
		rect.set(0f, top, width, top + trackHeight);
		paint.setColor(checked ? TRACK_ON : TRACK_OFF);
		canvas.drawRoundRect(rect, trackHeight * 0.5f, trackHeight * 0.5f, paint);
		float inset = height * 0.08f;
		float radius = (height - inset * 2f) * 0.5f;
		float cx = checked ? width - inset - radius : inset + radius;
		paint.setColor(THUMB);
		canvas.drawCircle(cx, height * 0.5f, radius, paint);
	}
}
