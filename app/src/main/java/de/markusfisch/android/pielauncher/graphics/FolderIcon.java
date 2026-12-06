package de.markusfisch.android.pielauncher.graphics;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.List;

// A folder glyph with up to four of the contained app icons and the name,
// so a folder is recognizable on the pie and in the drawer.
public final class FolderIcon {
	public static final int PREVIEW_LIMIT = 4;

	private static final int SIZE = 192;
	private static final int COLOR_BODY = 0xff134dca;
	private static final int COLOR_TAB = 0xff3d6fe0;
	private static final int COLOR_POCKET = 0x33ffffff;

	private FolderIcon() {
	}

	public static Bitmap create(String name, List<Bitmap> icons) {
		Bitmap bitmap = Bitmap.createBitmap(
				SIZE, SIZE, Bitmap.Config.ARGB_8888);
		Canvas canvas = new Canvas(bitmap);
		Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		paint.setStyle(Paint.Style.FILL);
		paint.setColor(COLOR_BODY);
		RectF body = new RectF(8f, 48f, SIZE - 8f, SIZE - 8f);
		canvas.drawRoundRect(body, 28f, 28f, paint);
		paint.setColor(COLOR_TAB);
		RectF tab = new RectF(8f, 22f, SIZE * 0.48f, 62f);
		canvas.drawRoundRect(tab, 14f, 14f, paint);
		paint.setColor(COLOR_BODY);
		canvas.drawRect(8f, 46f, SIZE * 0.42f, 64f, paint);
		paint.setColor(COLOR_POCKET);
		canvas.drawRoundRect(
				new RectF(24f, 68f, SIZE - 24f, SIZE - 46f),
				16f, 16f, paint);

		int count = icons == null ? 0 : Math.min(PREVIEW_LIMIT, icons.size());
		int drawn = 0;
		if (count > 0) {
			Paint iconPaint = new Paint(
					Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
			int grid = count == 1 ? 1 : 2;
			int rows = count > 2 ? 2 : 1;
			int gap = 8;
			int left0 = 36;
			int top0 = 76;
			int availW = SIZE - left0 * 2;
			int availH = SIZE - top0 - 52;
			int cellW = (availW - gap * (grid - 1)) / grid;
			int cellH = (availH - gap * (rows - 1)) / rows;
			int cell = Math.min(cellW, cellH);
			int gridWidth = cell * grid + gap * (grid - 1);
			int originX = (SIZE - gridWidth) / 2;
			for (int i = 0; i < count; ++i) {
				Bitmap icon = icons.get(i);
				if (icon == null || icon.isRecycled()) {
					continue;
				}
				int col = drawn % grid;
				int row = drawn / grid;
				int left = originX + col * (cell + gap);
				int top = top0 + row * (cell + gap);
				if (count == 1) {
					left = (SIZE - cell) / 2;
				}
				canvas.drawBitmap(icon, null,
						new Rect(left, top, left + cell, top + cell),
						iconPaint);
				++drawn;
			}
		}

		paint.setColor(0xffffffff);
		paint.setTextAlign(Paint.Align.CENTER);
		paint.setTextSize(22f);
		String label = name == null ? "" : name;
		canvas.drawText(fit(label, paint, SIZE - 28f),
				SIZE / 2f, SIZE - 18f, paint);
		return bitmap;
	}

	private static String fit(String text, Paint paint, float maxWidth) {
		if (text.length() == 0 || paint.measureText(text) <= maxWidth) {
			return text;
		}
		String ellipsis = "...";
		float ellipsisWidth = paint.measureText(ellipsis);
		int end = text.length();
		while (end > 0 &&
				paint.measureText(text, 0, end) + ellipsisWidth > maxWidth) {
			--end;
		}
		return end == 0 ? ellipsis : text.substring(0, end) + ellipsis;
	}
}
