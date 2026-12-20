package lyysmcmod2026122000.client.glass;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;

public final class GlassSpriteTable {
	public static final int MAX_ENTRIES = 40;
	public static final int TABLE_BYTES = 16 + MAX_ENTRIES * 16 * 3;

	private static final Entry[] ENTRIES = buildEntries();

	private GlassSpriteTable() {
	}

	private record Entry(String spritePath, float r, float g, float b, float density, float kind) {
	}

	private static Entry[] buildEntries() {
		java.util.List<Entry> entries = new java.util.ArrayList<>();
		// 普通玻璃：模拟真实浮法玻璃的淡青绿色铁杂质吸收，透光但带一点青绿，区别于白色染色玻璃
		entries.add(new Entry("block/glass", 0.90f, 0.97f, 0.95f, 0.30f, 0.0f));
		entries.add(new Entry("block/glass_pane_top", 0.90f, 0.97f, 0.95f, 0.40f, 1.0f));

		String[] names = {
			"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
			"light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
		};
		float[][] tints = {
			// 白色染色玻璃：乳白雾化（kind=3，着色器里额外叠加散射雾白），与普通玻璃的清透青绿区分开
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
			// kind=3：白色染色玻璃（乳白雾化散射），其余染色玻璃 kind=0
			float kind = name.equals("white") ? 3.0f : 0.0f;
			entries.add(new Entry("block/" + name + "_stained_glass", r, g, b, 1.35f, kind));
			entries.add(new Entry("block/" + name + "_stained_glass_pane_top", r, g, b, 1.35f, kind));
		}

		entries.add(new Entry("block/tinted_glass", 0.22f, 0.23f, 0.26f, 1.25f, 2.0f));
		return entries.toArray(new Entry[0]);
	}

	public static ByteBuffer build() {
		ByteBuffer buffer = ByteBuffer.allocateDirect(TABLE_BYTES).order(ByteOrder.nativeOrder());

		float[] rects = new float[MAX_ENTRIES * 4];
		float[] infos = new float[MAX_ENTRIES * 4];
		float[] aux = new float[MAX_ENTRIES * 4];
		int count = 0;

		TextureAtlas atlas = null;
		try {
			atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		} catch (Throwable ignored) {
			atlas = null;
		}

		if (atlas != null) {
			for (Entry entry : ENTRIES) {
				if (count >= MAX_ENTRIES) {
					break;
				}

				TextureAtlasSprite sprite;
				try {
					sprite = atlas.getSprite(Identifier.withDefaultNamespace(entry.spritePath()));
				} catch (Throwable ignored) {
					continue;
				}

				int base = count * 4;
				rects[base] = sprite.getU0();
				rects[base + 1] = sprite.getV0();
				rects[base + 2] = sprite.getU1();
				rects[base + 3] = sprite.getV1();

				infos[base] = entry.r();
				infos[base + 1] = entry.g();
				infos[base + 2] = entry.b();
				infos[base + 3] = entry.density();

				aux[base] = entry.kind();
				aux[base + 1] = 0.0f;
				aux[base + 2] = 0.0f;
				aux[base + 3] = 0.0f;
				count++;
			}
		}

		buffer.putFloat(count);
		buffer.putFloat(0.0f);
		buffer.putFloat(0.0f);
		buffer.putFloat(0.0f);
		putFloats(buffer, rects);
		putFloats(buffer, infos);
		putFloats(buffer, aux);
		buffer.flip();
		return buffer;
	}

	private static void putFloats(final ByteBuffer buffer, final float[] values) {
		for (float value : values) {
			buffer.putFloat(value);
		}
	}
}
