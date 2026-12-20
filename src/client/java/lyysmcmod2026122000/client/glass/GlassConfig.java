package lyysmcmod2026122000.client.glass;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

public final class GlassConfig {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("lyys-glass.json");
	public static final int CURRENT_VERSION = 6;

	public static final List<String> PARAM_NAMES = List.of(
		"refraction", "fresnel", "reflection", "thickness", "absorption",
		"dispersion", "roughness", "layers"
	);

	private static GlassConfig instance = new GlassConfig();

	public int version = CURRENT_VERSION;
	public boolean enabled = true;
	public boolean adaptiveLayers = true;
	public float refraction = 1.0f;
	public float fresnel = 1.0f;
	public float reflection = 1.0f;
	/** 几何折射厚度（方块）：越厚折射视差与边缘透镜感越强；染色吸收已与此厚度解耦 */
	public float thickness = 0.55f;
	public float absorption = 1.0f;
	/** 色散强度：红/绿/蓝三通道折射率差，0 = 无色散 */
	public float dispersion = 1.2f;
	/** 反射/折射的轻微粗糙度（0 = 镜面，1 = 明显柔化） */
	public float roughness = 0.06f;
			/** 最大深度剥离层数（1..GlassPipelines.MAX_LAYERS）；自适应开启时仅作上限 */
	public int maxLayers = 8;

	private GlassConfig() {
	}

	public static GlassConfig get() {
		return instance;
	}

	public static void load() {
		if (Files.exists(PATH)) {
			try {
				GlassConfig parsed = GSON.fromJson(Files.readString(PATH, StandardCharsets.UTF_8), GlassConfig.class);
				if (parsed != null) {
					int fromVersion = parsed.version;
					boolean migrated = fromVersion != CURRENT_VERSION;
					if (fromVersion < 4) {
						// v3 及更早版本把 thickness 当作染色吸收基准（0.125）；v4 起厚度只影响几何折射，迁移到更真实的厚度与色散默认值
						parsed.thickness = 0.55f;
						parsed.dispersion = 1.2f;
						parsed.roughness = 0.06f;
					}
					parsed.sanitize();
					parsed.version = CURRENT_VERSION;
					instance = parsed;
					if (migrated) {
						save();
					}
					return;
				}
			} catch (Exception e) {
				LOGGER.error("Failed to load glass config from {}, using defaults", PATH, e);
			}
		}
		instance = new GlassConfig();
		save();
	}

	public static void save() {
		try {
			Files.createDirectories(PATH.getParent());
			Files.writeString(PATH, GSON.toJson(instance), StandardCharsets.UTF_8);
		} catch (IOException e) {
			LOGGER.error("Failed to save glass config to {}", PATH, e);
		}
	}

	public static void reset() {
		instance = new GlassConfig();
		save();
	}

	public boolean setParam(String name, float value) {
		if (Float.isNaN(value) || Float.isInfinite(value)) {
			return false;
		}
		float v = Math.max(0.0f, value);
		switch (name.toLowerCase()) {
			case "refraction" -> this.refraction = clamp(v, 0.0f, 3.0f);
			case "fresnel" -> this.fresnel = clamp(v, 0.0f, 1.0f);
			case "reflection" -> this.reflection = clamp(v, 0.0f, 3.0f);
			case "thickness" -> this.thickness = clamp(v, 0.0f, 2.0f);
			case "absorption" -> this.absorption = clamp(v, 0.0f, 3.0f);
			case "dispersion" -> this.dispersion = clamp(v, 0.0f, 3.0f);
			case "roughness" -> this.roughness = clamp(v, 0.0f, 1.0f);
									case "layers" -> this.maxLayers = Math.round(clamp(v, 1.0f, GlassPipelines.MAX_LAYERS));
			default -> {
				return false;
			}
		}
		save();
		return true;
	}

	public String paramSummary() {
		return String.format(
			"refraction=%.2f fresnel=%.2f reflection=%.2f thickness=%.3f absorption=%.2f dispersion=%.2f roughness=%.2f layers=%d",
			refraction, fresnel, reflection, thickness, absorption, dispersion, roughness, maxLayers
		);
	}

	private void sanitize() {
		refraction = clamp(refraction, 0.0f, 3.0f);
		fresnel = clamp(fresnel, 0.0f, 1.0f);
		reflection = clamp(reflection, 0.0f, 3.0f);
		thickness = clamp(thickness, 0.0f, 2.0f);
		absorption = clamp(absorption, 0.0f, 3.0f);
		dispersion = clamp(dispersion, 0.0f, 3.0f);
		roughness = clamp(roughness, 0.0f, 1.0f);
						maxLayers = Math.max(1, Math.min(GlassPipelines.MAX_LAYERS, maxLayers));
	}

	private static float clamp(float v, float min, float max) {
		return v < min ? min : (v > max ? max : v);
	}
}