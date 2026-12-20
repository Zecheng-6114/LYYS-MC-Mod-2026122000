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
	// 配置版本：v2 起为物理光学参数语义（旧版配置加载时会自动重置为物理默认值）
	private static final int CONFIG_VERSION = 2;

	public static final List<String> PARAM_NAMES = List.of(
		"refraction", "fresnel", "reflection", "thickness", "absorption"
	);

	private static GlassConfig instance = new GlassConfig();

	// 字段默认值为 0：旧配置没有 version 字段时不会被 Gson 覆盖，从而能触发迁移
	public int version = 0;
	public boolean enabled = true;
	// 折射偏移倍率（1.0 = 真实物理折射）
	public float refraction = 1.0f;
	// 菲涅尔反射倍率（1.0 = 精确介质菲涅尔公式）
	public float fresnel = 1.0f;
	// 反射强度倍率（1.0 = 能量守恒）
	public float reflection = 1.0f;
	// 玻璃厚度（方块单位，1.0 = 1 格；0.125 = 1/8 格 = 2 像素 ≈ 12.5cm）
	public float thickness = 0.125f;
	// Beer-Lambert 吸收倍率
	public float absorption = 1.0f;

	private GlassConfig() {
	}

	public static GlassConfig get() {
		return instance;
	}

	public static void load() {
		if (Files.exists(PATH)) {
			try {
				String json = Files.readString(PATH, StandardCharsets.UTF_8);
				GlassConfig parsed = GSON.fromJson(json, GlassConfig.class);
				if (parsed != null) {
					if (parsed.version < CONFIG_VERSION) {
						int oldVersion = parsed.version;
						boolean wasEnabled = parsed.enabled;
						parsed = new GlassConfig();
						parsed.enabled = wasEnabled;
						instance = parsed;
						save();
						LOGGER.info(
							"原玻璃配置为旧版本 v{}，已迁移到物理光学配置 v{} 并保存（保留 enabled={}）",
							oldVersion,
							CONFIG_VERSION,
							wasEnabled
						);
						return;
					}
					parsed.sanitize();
					instance = parsed;
					LOGGER.info("Loaded glass config from {} ({})", PATH, instance.paramSummary());
					return;
				}
			} catch (Exception e) {
				LOGGER.error("Failed to load glass config from {}, using defaults", PATH, e);
			}
		} else {
			LOGGER.info("Glass config {} not found, using defaults", PATH);
		}

		instance = new GlassConfig();
		save();
	}

	public static void save() {
		try {
			instance.version = CONFIG_VERSION;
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
			default -> {
				return false;
			}
		}

		save();
		return true;
	}

	public String paramSummary() {
		return String.format(
			"refraction=%.2f fresnel=%.2f reflection=%.2f thickness=%.3f absorption=%.2f",
			refraction, fresnel, reflection, thickness, absorption
		);
	}

	private void sanitize() {
		version = CONFIG_VERSION;
		refraction = clamp(refraction, 0.0f, 3.0f);
		fresnel = clamp(fresnel, 0.0f, 1.0f);
		reflection = clamp(reflection, 0.0f, 3.0f);
		thickness = clamp(thickness, 0.0f, 2.0f);
		absorption = clamp(absorption, 0.0f, 3.0f);
	}

	private static float clamp(float v, float min, float max) {
		return v < min ? min : (v > max ? max : v);
	}
}
