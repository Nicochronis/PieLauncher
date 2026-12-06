package de.markusfisch.android.pielauncher.graphics;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;

import java.util.List;

// A circular window onto a ring of the folder's app icons.
// The still bitmap is the ring at rest. On the pie the same cached icons
// are drawn live so the ring can turn and the window can grow.
public final class FolderIcon {
	private static final int SIZE = 192;
	private static final int SCALED = 96;
	private static final int COLOR_DISC = 0xee16284a;
	private static final int COLOR_SOLID = 0xff10245a;
	private static final int COLOR_RIM = 0xffc5d4ff;
	private static final float BEZIER = 0.55228475f;

	private static final Path UNIT_CIRCLE = new Path();

	static {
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

	// Filled by the pie each frame from the current settings. One instance
	// is reused so the draw path does not allocate.
	public static final class Style {
		public float baseRevs = 4.5f;
		public float curve = 4.5f;
		public float lfoHz = 0.8f;
		public float depthMax = 0.7f;
		public int wave = 0;
		public float bubbleScale = 1.85f;
		public int maxVisible = 5;
		public boolean fisheye = true;
		public boolean glow = true;
		public boolean trail = false;
		public boolean frosted = true;
		public boolean easeOut = true;
		public boolean haptic = true;
	}

	public static final class Cylinder {
		private final Bitmap[] icons;
		private final int count;
		private final Paint paint = new Paint(
				Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
		private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final RadialGradient glowShader = new RadialGradient(
				0f, 0f, 1f, 0x88c5d4ff, 0x00c5d4ff, Shader.TileMode.CLAMP);
		private final Path clip = new Path();
		private final Matrix matrix = new Matrix();
		private final Rect iconDest = new Rect();
		private final Style rest = new Style();

		private float angle;
		private float omega;
		private float lfoTime;
		private float noiseA;
		private float noiseB = 0.37f;
		private float noisePhase;
		private long noiseState = 0x1234abcdL;
		private int lastTop = -1;
		private boolean tick;
		private boolean engaged;
		private float distance;
		private float drawCx;
		private float drawCy;
		private float drawR;
		private boolean placed;
		private int screenW = 10000;
		private int screenH = 10000;
		private float edgeMargin = 8f;
		private float labelRoom = 24f;
		private Style style = rest;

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
			glowPaint.setShader(glowShader);
			rest.bubbleScale = 1f;
			rest.maxVisible = 3;
			rest.glow = false;
			rest.trail = false;
			rest.frosted = true;
			rest.fisheye = true;
		}

		public boolean canSpin() {
			return count >= 3;
		}

		public boolean wantsFrames() {
			return engaged || Math.abs(omega) > 0.04f;
		}

		public boolean takeTick() {
			boolean had = tick;
			tick = false;
			return had;
		}

		public void setScreen(int width, int height, float margin, float label) {
			screenW = width;
			screenH = height;
			edgeMargin = margin;
			labelRoom = label;
		}

		public float centerX() {
			return drawCx;
		}

		public float centerY() {
			return drawCy;
		}

		public float outerRadius() {
			return drawR;
		}

		public boolean hasPlacement() {
			return placed;
		}

		// Integrates the ring angle from this frame's dt. d is 0 at the pie
		// center and 1 at the slice. Speed changes never move the angle by
		// themselves; only the integrated omega does.
		public void drive(float dt, boolean engaged, float d, Style style) {
			if (dt < 0f) {
				dt = 0f;
			} else if (dt > 0.05f) {
				dt = 0.05f;
			}
			if (style == null) {
				style = rest;
			}
			this.style = style;
			frameDt = dt;
			noisePhaseArmed = style.wave == 2;
			this.engaged = engaged && count > 0;
			distance = engaged ? clamp01(d) : 0f;
			lfoTime += dt;
			float lfo = waveform(style);
			float target = 0f;
			if (this.engaged && canSpin()) {
				float fd = (float) Math.exp(style.curve * (distance - 1f));
				float depth = style.depthMax * distance;
				float mod = 1f + depth * lfo;
				if (mod < 0f) {
					mod = 0f;
				}
				target = style.baseRevs * (float) (Math.PI * 2d) * fd * mod;
			}
			if (style.easeOut) {
				float tau = this.engaged ? 0.06f : 0.38f;
				float blend = 1f - (float) Math.exp(-dt / tau);
				omega += (target - omega) * blend;
			} else {
				omega = target;
			}
			angle += omega * dt;
			if (this.engaged && style.haptic && canSpin() &&
					Math.abs(omega) > 0.25f) {
				int top = topIndex();
				if (lastTop >= 0 && top != lastTop) {
					tick = true;
				}
				lastTop = top;
			} else if (!this.engaged) {
				lastTop = canSpin() ? topIndex() : -1;
			}
		}

		public Bitmap snapshot() {
			android.graphics.Bitmap bitmap = Bitmap.createBitmap(
					SIZE, SIZE, Bitmap.Config.ARGB_8888);
			Style saved = style;
			float savedD = distance;
			float savedA = angle;
			boolean savedE = engaged;
			style = rest;
			distance = 0f;
			angle = 0f;
			engaged = false;
			screenW = SIZE;
			screenH = SIZE;
			edgeMargin = 0f;
			labelRoom = 0f;
			draw(new Canvas(bitmap), SIZE * 0.5f, SIZE * 0.5f, SIZE, 255);
			style = saved;
			distance = savedD;
			angle = savedA;
			engaged = savedE;
			return bitmap;
		}

		public void draw(
				Canvas canvas,
				float cx,
				float cy,
				float baseDiameter,
				int alpha) {
			if (alpha <= 0 || baseDiameter < 2f) {
				return;
			}
			Style look = style == null ? rest : style;
			float growth = smooth(distance);
			float scale = 1f + (look.bubbleScale - 1f) * growth;
			float half = baseDiameter * 0.5f * scale;
			float maxX = Math.min(cx - edgeMargin, screenW - cx - edgeMargin);
			float maxY = Math.min(cy - edgeMargin,
					screenH - cy - edgeMargin - labelRoom);
			if (maxX > 4f) {
				half = Math.min(half, maxX);
			}
			if (maxY > 4f) {
				half = Math.min(half, maxY);
			}
			drawCx = cx;
			drawCy = cy;
			drawR = half;
			placed = true;
			float windowR = half * 0.9f;
			float lfo = waveform(look);
			if (look.glow && (engaged || Math.abs(omega) > 0.05f)) {
				float pulse = 0.45f + 0.55f * (0.5f + 0.5f * lfo);
				matrix.setScale(windowR * 1.85f, windowR * 1.85f);
				matrix.postTranslate(cx, cy);
				glowShader.setLocalMatrix(matrix);
				glowPaint.setAlpha(Math.round(alpha * 0.85f * pulse));
				canvas.drawCircle(cx, cy, windowR * 1.7f, glowPaint);
			}
			if (look.frosted) {
				paint.setStyle(Paint.Style.FILL);
				paint.setColor(0x55000000);
				paint.setAlpha(Math.round(alpha * 0.45f));
				canvas.drawCircle(cx, cy + windowR * 0.08f,
						windowR * 1.06f, paint);
			}
			canvas.save();
			clipToCircle(canvas, cx, cy, windowR);
			paint.setStyle(Paint.Style.FILL);
			if (look.frosted) {
				paint.setColor(COLOR_DISC);
				paint.setAlpha(Math.round(alpha * 0.72f));
			} else {
				paint.setColor(COLOR_SOLID);
				paint.setAlpha(alpha);
			}
			canvas.drawCircle(cx, cy, windowR, paint);
			if (count >= 3) {
				int maxVisible = look.maxVisible < 3 ? 3 : look.maxVisible;
				if (maxVisible > 5) {
					maxVisible = 5;
				}
				float visible = 3f + (maxVisible - 3f) * growth;
				if (visible > count) {
					visible = count;
				}
				float revs = Math.abs(omega) / (float) (Math.PI * 2d);
				float trailAmt = (revs - 1.25f) / 3.5f;
				if (trailAmt < 0f) {
					trailAmt = 0f;
				} else if (trailAmt > 1f) {
					trailAmt = 1f;
				}
				if (look.trail && trailAmt > 0.02f) {
					float lag = Math.min(0.4f, Math.abs(omega) * 0.01f);
					float sign = omega < 0f ? -1f : 1f;
					drawRing(canvas, cx, cy, windowR, visible,
							angle - sign * lag,
							Math.round(alpha * 0.34f * trailAmt), false);
					drawRing(canvas, cx, cy, windowR, visible,
							angle - sign * lag * 0.45f,
							Math.round(alpha * 0.18f * trailAmt), false);
				}
				drawRing(canvas, cx, cy, windowR, visible, angle, alpha,
						look.fisheye);
			} else if (count == 2) {
				drawCentered(canvas, cx, cy, windowR, alpha, 0.9f, true);
			} else if (count == 1) {
				drawCentered(canvas, cx, cy, windowR, alpha, 1.2f, false);
			}
			canvas.restore();
			paint.setStyle(Paint.Style.STROKE);
			paint.setStrokeWidth(Math.max(1.5f, windowR * 0.045f));
			int rim = COLOR_RIM;
			if (look.glow) {
				float pulse = 0.65f + 0.35f * lfo;
				paint.setAlpha(Math.round(alpha * (0.55f + 0.45f * pulse)));
			} else {
				paint.setAlpha(alpha);
			}
			paint.setColor(rim);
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
				float visible,
				float spin,
				int alpha,
				boolean fisheye) {
			if (count < 1 || alpha <= 0) {
				return;
			}
			double step = Math.PI * 2d / count;
			float span = (visible - 1f) * (float) step;
			if (span < (float) step) {
				span = (float) step;
			}
			float maxSpan = (float) (Math.PI * 1.15d);
			if (span > maxSpan) {
				span = maxSpan;
			}
			float ringR = windowR / (2f * (float) Math.sin(span * 0.25d));
			float iconSize = windowR * (visible > 4.2f ? 0.62f : 0.78f);
			float reach = windowR + iconSize;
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
					drawOnRing(canvas, i, cx, cy, ringR, windowR,
							step * i + spin, iconSize, reachSq, alpha,
							fisheye);
				}
			}
			drawOnRing(canvas, closest, cx, cy, ringR, windowR,
					step * closest + spin, iconSize, reachSq, alpha, fisheye);
		}

		private void drawOnRing(
				Canvas canvas,
				int index,
				float cx,
				float cy,
				float ringR,
				float windowR,
				double theta,
				float iconSize,
				float reachSq,
				int alpha,
				boolean fisheye) {
			float x = cx + ringR * (float) Math.sin(theta);
			float y = cy + ringR * (float) (1d - Math.cos(theta));
			float dx = x - cx;
			float dy = y - cy;
			float distSq = dx * dx + dy * dy;
			if (distSq > reachSq) {
				return;
			}
			float norm = windowR <= 0f ? 1f :
					(float) Math.sqrt(distSq) / windowR;
			if (norm > 1.15f) {
				return;
			}
			float fish = 1f;
			int fade = alpha;
			if (fisheye) {
				float t = norm > 1f ? 1f : norm;
				fish = 1f - 0.5f * t;
				fade = Math.round(alpha * (1f - 0.72f * t));
			}
			float size = iconSize * fish;
			blit(canvas, index, x - size * 0.5f, y - size * 0.5f, size, fade);
		}

		private static float centerDistSq(float ringR, double theta) {
			float x = ringR * (float) Math.sin(theta);
			float y = ringR * (float) (1d - Math.cos(theta));
			return x * x + y * y;
		}

		private int topIndex() {
			double step = Math.PI * 2d / count;
			int best = 0;
			double bestAbs = 99d;
			for (int i = 0; i < count; ++i) {
				double a = step * i + angle;
				a = a % (Math.PI * 2d);
				if (a > Math.PI) {
					a -= Math.PI * 2d;
				} else if (a < -Math.PI) {
					a += Math.PI * 2d;
				}
				double abs = a < 0d ? -a : a;
				if (abs < bestAbs) {
					bestAbs = abs;
					best = i;
				}
			}
			return best;
		}

		private float waveform(Style look) {
			float hz = look.lfoHz <= 0f ? 0.8f : look.lfoHz;
			if (look.wave == 1) {
				float p = lfoTime * hz;
				p = p - (float) Math.floor(p);
				return p < 0.5f ? 4f * p - 1f : 3f - 4f * p;
			}
			if (look.wave == 2) {
				noisePhase += (lfoTimeAdvance(hz));
				return noiseA + (noiseB - noiseA) * smooth(noisePhase);
			}
			return (float) Math.sin(lfoTime * hz * Math.PI * 2d);
		}

		// Advances the noise phase by this frame only. waveform() is called
		// more than once per frame, so the step is applied from a stored dt.
		private float frameDt;

		public void noteFrame(float dt) {
			frameDt = dt;
			noisePhaseArmed = lookUsesNoise();
		}

		private boolean noisePhaseArmed;

		private boolean lookUsesNoise() {
			return style != null && style.wave == 2;
		}

		private float lfoTimeAdvance(float hz) {
			if (!noisePhaseArmed) {
				return 0f;
			}
			noisePhaseArmed = false;
			float step = frameDt * hz;
			float phase = noisePhase + step;
			while (phase >= 1f) {
				phase -= 1f;
				noiseA = noiseB;
				noiseB = nextNoise();
			}
			noisePhase = phase;
			return 0f;
		}

		private float nextNoise() {
			noiseState = noiseState * 1664525L + 1013904223L;
			int bits = (int) (noiseState >> 16) & 0xffff;
			return bits / 32767.5f - 1f;
		}

		private void blit(
				Canvas canvas,
				int index,
				float left,
				float top,
				float size,
				int alpha) {
			if (alpha <= 0 || index < 0 || index >= count) {
				return;
			}
			Bitmap bitmap = icons[index];
			if (bitmap == null || bitmap.isRecycled()) {
				return;
			}
			int l = Math.round(left);
			int t = Math.round(top);
			int s = Math.max(1, Math.round(size));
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

		private static float clamp01(float v) {
			if (v < 0f) {
				return 0f;
			}
			return v > 1f ? 1f : v;
		}

		private static float smooth(float d) {
			float t = clamp01(d);
			return t * t * (3f - 2f * t);
		}
	}
}
