package lyysmcmod2026122000.client.glass;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

public final class GlassCommands {
	private GlassCommands() {
	}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
			ClientCommands.literal("lyysglass")
				.executes(context -> status(context.getSource()))
				.then(ClientCommands.literal("status").executes(context -> status(context.getSource())))
				.then(ClientCommands.literal("on").executes(context -> {
					GlassConfig.get().enabled = true;
					GlassConfig.save();
					context.getSource().sendFeedback(Component.literal("§a[LYYS Glass] 已开启自定义玻璃渲染"));
					return 1;
				}))
				.then(ClientCommands.literal("off").executes(context -> {
					GlassConfig.get().enabled = false;
					GlassConfig.save();
					context.getSource().sendFeedback(Component.literal("§e[LYYS Glass] 已关闭，恢复原版玻璃渲染"));
					return 1;
				}))
				.then(ClientCommands.literal("toggle").executes(context -> {
					GlassConfig config = GlassConfig.get();
					config.enabled = !config.enabled;
					GlassConfig.save();
					context.getSource().sendFeedback(Component.literal(
						config.enabled ? "§a[LYYS Glass] 已开启自定义玻璃渲染" : "§e[LYYS Glass] 已关闭，恢复原版玻璃渲染"
					));
					return 1;
				}))
				.then(ClientCommands.literal("adaptive")
					.executes(context -> {
						context.getSource().sendFeedback(Component.literal(
							"§b[LYYS Glass] 自适应层数: " + (GlassConfig.get().adaptiveLayers ? "§a开启" : "§c关闭")
						));
						return 1;
					})
					.then(ClientCommands.literal("on").executes(context -> {
						GlassConfig.get().adaptiveLayers = true;
						GlassConfig.save();
						context.getSource().sendFeedback(Component.literal("§a[LYYS Glass] 已开启自适应剥离层数"));
						return 1;
					}))
					.then(ClientCommands.literal("off").executes(context -> {
						GlassConfig.get().adaptiveLayers = false;
						GlassConfig.save();
						context.getSource().sendFeedback(Component.literal("§e[LYYS Glass] 已关闭自适应，固定跑最大层数"));
						return 1;
					})))
				.then(ClientCommands.literal("reload").executes(context -> {
					GlassConfig.load();
					context.getSource().sendFeedback(Component.literal(
						"§a[LYYS Glass] 已重新加载配置: " + (GlassConfig.get().enabled ? "开启" : "关闭")
					));
					return 1;
				}))
				.then(ClientCommands.literal("save").executes(context -> {
					GlassConfig.save();
					context.getSource().sendFeedback(Component.literal("§a[LYYS Glass] 配置已保存"));
					return 1;
				}))
				.then(ClientCommands.literal("reset").executes(context -> {
					GlassConfig.reset();
					context.getSource().sendFeedback(Component.literal("§a[LYYS Glass] 已恢复默认参数: " + GlassConfig.get().paramSummary()));
					return 1;
				}))
				.then(ClientCommands.literal("set")
					.then(ClientCommands.argument("param", StringArgumentType.word())
						.suggests((context, builder) -> {
							for (String name : GlassConfig.PARAM_NAMES) {
								builder.suggest(name);
							}
							return builder.buildFuture();
						})
						.then(ClientCommands.argument("value", FloatArgumentType.floatArg(-100.0f, 100.0f))
							.executes(context -> {
								String param = StringArgumentType.getString(context, "param");
								float value = FloatArgumentType.getFloat(context, "value");
								if (GlassConfig.get().setParam(param, value)) {
									context.getSource().sendFeedback(Component.literal(
										"§a[LYYS Glass] " + param + " = " + String.format("%.2f", value)
									));
									return 1;
								} else {
									context.getSource().sendError(Component.literal(
										"§c[LYYS Glass] 未知参数: " + param + "，可用: " + String.join(", ", GlassConfig.PARAM_NAMES)
									));
									return 0;
								}
							}))))
		));
	}

	private static int status(FabricClientCommandSource source) {
		GlassConfig config = GlassConfig.get();
		source.sendFeedback(Component.literal("§b[LYYS Glass] 状态: " + (config.enabled ? "§a开启" : "§c关闭")));
		source.sendFeedback(Component.literal("§b[LYYS Glass] 参数: §f" + config.paramSummary()));
		source.sendFeedback(Component.literal("§b[LYYS Glass] 自适应层数: §f" + (config.adaptiveLayers ? "开启" : "关闭")
			+ " §7(" + GlassRenderer.debugStatus() + ")"));
		source.sendFeedback(Component.literal("§7物理含义: thickness=玻璃厚度(方块), dispersion=色散, roughness=反射柔化"));
		source.sendFeedback(Component.literal("§7用法: /lyysglass <on|off|toggle|status|adaptive <on|off>|reload|save|reset|set <param> <value>>"));
		return 1;
	}
}