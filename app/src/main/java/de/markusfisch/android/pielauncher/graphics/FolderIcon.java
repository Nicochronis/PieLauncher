package de.markusfisch.android.pielauncher.graphics;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;

import java.util.List;

// A circular window onto a ring of the folder's app icons. The bitmap is
// the ring at rest. While the pie highlights the folder, the same cached
// icons are drawn live so the ring can turn without allocating.
public final class FolderIcon {
	private static final int SIZE = 192;
	private static final int SCALED = 128;
	private static final int COLOR_DISC = 0xff10245a;
	private static final int COLOR_RIM = 0xff9eb6ff;
	private static final long STEP_MILLIS = 420L;
	private static final float BEZIER = 0.55228475f;

	private static final Path UNIT_CIRCLE = new Path();
	private static final Rect SNAPSHOT = new Rect(0, 0, SIZE, SIZE);

	static {
		// Unit circle at the origin. addCircle() needs API 21.
		UNIT_CIRCLE.moveTo(0f, -1f);
		UNIT_CIRCLE.cubicTo(BEZIER, -1f, 1f, -BEZIER, 1f, 0f);
		UNIT_CIRCLE.cubicTo(1f, BEZIER, BEZIER, 1f, 0f, 1f);
		UNIT_CIRCLE.cubicTo(-BEZIER, 1f, -1f, BEZIER, -1f, 0f);
		UNIT_CIRCLE.cubicTo(-1f, -BEZIER, -BEZIER, -1f, 0f, -1f);
		UNIT_CIRCLE.close();
	}

	private FolderIcon() {
	}

	public static Cylinder create(List<Bitmap> icons) {
		return new Cylinder(icons);
	}

	public static final class Cylinder {
		private final Bitmap[] icons;
		private final int count;
		private final Paint paint = new Paint(
				Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
		private final Path clip = new Path();
		private final Matrix matrix = new Matrix();
		private final Rect iconDest = new Rect();
		private boolean active;
		private long spinStart;

		private Cylinder(List<Bitmap> sources) {
			int n = sources == null ? 0 : sources.size();
			Bitmap[] scaled = new Bitmap[n];
			int kept = 0;
			for (int i = 0; i < n; ++i) {
				Bitmap bitmap = scale(sources.get(i));
				if (bitmap != null) {
					scaled[kept++] = bitmap;
				}
			}
			if (kept == n) {
				icons = scaled;
			} else {
				icons = new Bitmap[kept];
				System.arraycopy(scaled, 0, icons, 0, kept);
			}
			count = kept;
		}

		public boolean canSpin() {
			return count >= 3;
		}

		public boolean isActive() {
			return active;
		}

		public void setActive(boolean active) {
			if (!canSpin() || active == this.active) {
				return;
			}
			this.active = active;
			if (active) {
				spinStart = SystemClock.uptimeMillis();
			}
		}

		public Bitmap snapshot() {
			Bitmap bitmap = Bitmap.createBitmap(
					SIZE, SIZE, Bitmap.Config.ARGB_8888);
			boolean was = active;
			active = false;
			draw(new Canvas(bitmap), SNAPSHOT, 255);
			active = was;
			return bitmap;
		}

		public void draw(Canvas canvas, Rect bounds, int alpha) {
			if (alpha <= 0 || bounds.width() < 2 || bounds.height() < 2) {
				return;
			}
			float cx = bounds.exactCenterX();
			float cy = bounds.exactCenterY();
			float windowR = Math.min(bounds.width(), bounds.height()) * 0.46f;
			canvas.save();
			clipToCircle(canvas, cx, cy, windowR);
			paint.setStyle(Paint.Style.FILL);
			paint.setColor(COLOR_DISC);
			paint.setAlpha(alpha);
			canvas.drawCircle(cx, cy, windowR, paint);
			if (count >= 3) {
				drawRing(canvas, cx, cy, windowR, alpha);
			} else if (count == 2) {
				drawCentered(canvas, cx, cy, windowR, alpha, 0.9f, true);
			} else if (count == 1) {
				drawCentered(canvas, cx, cy, windowR, alpha, 1.25f, false);
			}
			canvas.restore();
			paint.setStyle(Paint.Style.STROKE);
			paint.setStrokeWidth(Math.max(1f, windowR * 0.08f));
			paint.setColor(COLOR_RIM);
			paint.setAlpha(alpha);
			canvas.drawCircle(cx, cy, windowR, paint);
			paint.setStyle(Paint.Style.FILL);
		}

		private void drawCentered(
				Canvas canvas,
				float cx,
				float cy,
				float windowR,
				int alpha,
				float scale,
				boolean pair) {
			float size = windowR * scale;
			float top = cy - size * 0.5f;
			if (!pair) {
				blit(canvas, 0, cx - size * 0.5f, top, size, alpha);
				return;
			}
			float gap = size * 0.1f;
			float total = size * 2f + gap;
			float left = cx - total * 0.5f;
			blit(canvas, 0, left, top, size, alpha);
			blit(canvas, 1, left + size + gap, top, size, alpha);
		}

		private void drawRing(
				Canvas canvas,
				float cx,
				float cy,
				float windowR,
				int alpha) {
			double step = Math.PI * 2d / count;
			double spin = 0d;
			if (active) {
				spin = (SystemClock.uptimeMillis() - spinStart) /
						(double) STEP_MILLIS * step;
			}
			float ringR = windowR / (2f * (float) Math.sin(step * 0.5d));
			float iconSize = windowR * 0.86f;
			float reach = windowR + iconSize * 0.5f;
			float reachSq = reach * reach;
			int closest = 0;
			float closestDist = Float.MAX_VALUE;
			for (int i = 0; i < count; ++i) {
				float dist = centerDistSq(ringR, step * i + spin);
				if (dist < closestDist) {
					closestDist = dist;
					closest = i;
				}
			}
			for (int i = 0; i < count; ++i) {
				if (i != closest) {
					drawOnRing(canvas, i, cx, cy, ringR, step * i + spin,
							iconSize, reachSq, alpha);
				}
			}
			drawOnRing(canvas, closest, cx, cy, ringR, step * closest + spin,
					iconSize, reachSq, alpha);
		}

		private void drawOnRing(
				Canvas canvas,
				int index,
				float cx,
				float cy,
				float ringR,
				double theta,
				float iconSize,
				float reachSq,
				int alpha) {
			float x = cx + ringR * (float) Math.sin(theta);
			float y = cy + ringR * (float) (1d - Math.cos(theta));
			float dx = x - cx;
			float dy = y - cy;
			if (dx * dx + dy * dy > reachSq) {
				return;
			}
			blit(canvas, index, x - iconSize * 0.5f, y - iconSize * 0.5f,
					iconSize, alpha);
		}

		private static float centerDistSq(float ringR, double theta) {
			float x = ringR * (float) Math.sin(theta);
			float y = ringR * (float) (1d - Math.cos(theta));
			return x * x + y * y;
		}

		private void blit(
				Canvas canvas,
				int index,
				float left,
				float top,
				float size,
				int alpha) {
			Bitmap bitmap = icons[index];
			if (bitmap == null || bitmap.isRecycled()) {
				return;
			}
			int l = Math.round(left);
			int t = Math.round(top);
			int s = Math.round(size);
			iconDest.set(l, t, l + s, t + s);
			paint.setAlpha(alpha);
			canvas.drawBitmap(bitmap, null, iconDest, paint);
		}

		private void clipToCircle(Canvas canvas, float cx, float cy, float r) {
			clip.rewind();
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
				addCircle(cx, cy, r);
			} else {
				matrix.setScale(r, r);
				matrix.postTranslate(cx, cy);
				UNIT_CIRCLE.transform(matrix, clip);
			}
			canvas.clipPath(clip);
		}

		@TargetApi(Build.VERSION_CODES.LOLLIPOP)
		private void addCircle(float cx, float cy, float r) {
			clip.addCircle(cx, cy, r, Path.Direction.CW);
		}

		private static Bitmap scale(Bitmap src) {
			if (src == null || src.isRecycled()) {
				return null;
			}
			if (src.getWidth() == SCALED && src.getHeight() == SCALED) {
				return src;
			}
			return Bitmap.createScaledBitmap(src, SCALED, SCALED, true);
		}
	}
}
