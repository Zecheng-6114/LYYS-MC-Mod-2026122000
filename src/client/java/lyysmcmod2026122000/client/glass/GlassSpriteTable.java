package lyysmcmod2026122000.client.glass;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;

/**
 * 玻璃精灵表：把玻璃相关精灵在图集中的 UV 矩形、吸收色、种类编码进一个 UBO。
 * 图集只在资源重载时变化，所以这里缓存上次上传的内容，每帧只做一次轻量签名比对，
 * 只有 UV / 图集实例变化时才重新填充并上传，避免每帧分配直接字节缓冲与 35 次精灵查找后的重建。
 */
public final class GlassSpriteTable {
	public static final int MAX_ENTRIES = 40;
	public static final int TABLE_BYTES = 16 + MAX_ENTRIES * 16 * 3;

	private static final Entry[] ENTRIES = buildEntries();
	// 预生成 Identifier，避免每帧 refresh() 时重复分配 35 个对象
	private static final Identifier[] SPRITE_IDS = buildSpriteIds();
	private static final ByteBuffer BUFFER = ByteBuffer.allocateDirect(TABLE_BYTES).order(ByteOrder.nativeOrder());
	private static final float[] RECTS = new float[MAX_ENTRIES * 4];
	private static final float[] INFOS = new float[MAX_ENTRIES * 4];
	private static final float[] AUX = new float[MAX_ENTRIES * 4];
	private static long lastSignature = Long.MIN_VALUE;

	private GlassSpriteTable() {
	}

	private record Entry(String spritePath, float r, float g, float b, float density, float kind) {
	}

	private static Entry[] buildEntries() {
		java.util.List<Entry> entries = new java.util.ArrayList<>();
		// 普通玻璃：模拟真实浮法玻璃的淡青绿色铁杂质吸收，透光但带一点青绿，区别于白色染色玻璃
		entries.add(new Entry("block/glass", 0.90f, 0.97f, 0.95f, 0.30f, 0.0f));
		// 玻璃板边缘/接缝窄条面（glass_pane_top）：参数与玻璃本体一致（材质抹掉），
		// kind=4 仅用于标记：其中水平朝上/朝下的面（上下玻璃板相接处的接缝面）在玻璃层着色器中剔除，
		// 避免上下叠放的玻璃板中间出现一道多余的面；竖直的窄侧边仍按普通玻璃渲染。
		entries.add(new Entry("block/glass_pane_top", 0.90f, 0.97f, 0.95f, 0.30f, 4.0f));

		String[] names = {
			"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
			"light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
		};
		float[][] tints = {
			// 白色染色玻璃与其他染色玻璃一样按清透介质处理，没有额外雾化或自发光
			{0.930f, 0.935f, 0.930f},
			{0.95f, 0.55f, 0.15f},
			{0.85f, 0.35f, 0.80f},
			{0.45f, 0.72f, 0.95f},
			{0.95f, 0.88f, 0.30f},
			{0.55f, 0.88f, 0.25f},
			{0.95f, 0.55f, 0.72f},
			{0.45f, 0.48f, 0.50f},
			{0.70f, 0.72f, 0.74f},
			{0.20f, 0.65f, 0.70f},
			{0.55f, 0.25f, 0.75f},
			{0.25f, 0.35f, 0.85f},
			{0.55f, 0.35f, 0.20f},
			{0.25f, 0.55f, 0.25f},
			{0.85f, 0.20f, 0.20f},
			{0.12f, 0.12f, 0.14f}
		};

		for (int i = 0; i < names.length; i++) {
			String name = names[i];
			float r = tints[i][0];
			float g = tints[i][1];
			float b = tints[i][2];
			// 玻璃板主表面同样使用 block/<color>_stained_glass；窄边缘 pane_top 与染色玻璃本体同参数、材质抹掉
			entries.add(new Entry("block/" + name + "_stained_glass", r, g, b, 1.35f, 0.0f));
			entries.add(new Entry("block/" + name + "_stained_glass_pane_top", r, g, b, 1.35f, 4.0f));
		}

		entries.add(new Entry("block/tinted_glass", 0.22f, 0.23f, 0.26f, 1.25f, 2.0f));
		return entries.toArray(new Entry[0]);
	}

	private static Identifier[] buildSpriteIds() {
		Entry[] entries = ENTRIES;
		Identifier[] ids = new Identifier[entries.length];
		for (int i = 0; i < entries.length; i++) {
			ids[i] = Identifier.withDefaultNamespace(entries[i].spritePath());
		}
		return ids;
	}

	/**
	 * 检查图集是否变化；若变化则重建缓存的字节缓冲。
	 * @return true 表示缓冲内容已更新，需要重新上传到 GPU
	 */
	public static boolean refresh() {
		TextureAtlas atlas = null;
		try {
			atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		} catch (Throwable ignored) {
			atlas = null;
		}

		long signature = atlas == null ? 0L : 1469598103934665603L ^ (System.identityHashCode(atlas) * 0x9E3779B97F4A7C15L);
		int count = 0;

		if (atlas != null) {
			for (int i = 0; i < ENTRIES.length; i++) {
				if (count >= MAX_ENTRIES) {
					break;
				}
				Entry entry = ENTRIES[i];
				TextureAtlasSprite sprite;
				try {
					sprite = atlas.getSprite(SPRITE_IDS[i]);
				} catch (Throwable ignored) {
					continue;
				}
				if (sprite == null) {
					continue;
				}
				float u0 = sprite.getU0();
				float v0 = sprite.getV0();
				float u1 = sprite.getU1();
				float v1 = sprite.getV1();

				signature = mix(signature, Float.floatToIntBits(u0));
				signature = mix(signature, Float.floatToIntBits(v0));
				signature = mix(signature, Float.floatToIntBits(u1));
				signature = mix(signature, Float.floatToIntBits(v1));
				signature = mix(signature, count);

				int base = count * 4;
				RECTS[base] = u0;
				RECTS[base + 1] = v0;
				RECTS[base + 2] = u1;
				RECTS[base + 3] = v1;

				INFOS[base] = entry.r();
				INFOS[base + 1] = entry.g();
				INFOS[base + 2] = entry.b();
				INFOS[base + 3] = entry.density();

				AUX[base] = entry.kind();
				AUX[base + 1] = 0.0f;
				AUX[base + 2] = 0.0f;
				AUX[base + 3] = 0.0f;
				count++;
			}
		}
		signature = mix(signature, count);

		if (signature == lastSignature) {
			return false;
		}
		lastSignature = signature;

		ByteBuffer buffer = BUFFER;
		buffer.clear();
		buffer.putFloat(count);
		buffer.putFloat(0.0f);
		buffer.putFloat(0.0f);
		buffer.putFloat(0.0f);
		putFloats(buffer, RECTS);
		putFloats(buffer, INFOS);
		putFloats(buffer, AUX);
		buffer.flip();
		return true;
	}

	/** 返回当前缓存的精灵表字节缓冲（remaining 即有效数据）。调用前确保 refresh() 已执行。 */
	public static ByteBuffer buffer() {
		return BUFFER;
	}

	/** 让下一次 refresh() 强制重新填充（例如 GPU 缓冲被重新创建时）。 */
	public static void invalidate() {
		lastSignature = Long.MIN_VALUE;
	}

	private static long mix(final long hash, final int value) {
		long h = hash ^ (value & 0xFFFFFFFFL);
		return h * 1099511628211L;
	}

	private static void putFloats(final ByteBuffer buffer, final float[] values) {
		for (float value : values) {
			buffer.putFloat(value);
		}
	}
}