package com.example.mod;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.CommonColors;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.Properties;

public class MirrorTrackerMod implements ClientModInitializer {
    private static final double TARGET_RANGE = 2000.0;
    private static final String CONFIG_FILE = "mirror_tracker_26_4.properties";
    private static final String ROD_NAME = "nuke";

    /** /fire snaps the view to this angle. */
    private static final float FIRE_YAW = 3.9f;
    private static final float FIRE_PITCH = 33.9f;

    private static boolean isExecuting = false;
    private static int currentStepIndex = 0;
    private static int timerTicks = 0;
    private static int pendingInstaFireTicks = 0;

    // Tunable (saved to config/mirror_tracker_26_4.properties)
    private static double originX = 2720.0;
    private static double originZ = 192.0;
    private static double scaleX = MirrorLogic.BLOCKS_PER_BATCH_X;
    private static double scaleZ = MirrorLogic.BLOCKS_PER_BATCH_Z;
    private static double marginSeconds = 20.0;
    private static FlightModel flightModel = new FlightModel();

    // Last shot, for /mirror landed
    private static boolean hasShot = false;
    private static double plannedLandX = 0.0;
    private static double plannedLandZ = 0.0;

    // Impact timer (shown above the XP level)
    private static boolean timerActive = false;
    private static long timerEndNanos = 0L;
    private static long impactShownUntilNanos = 0L;

    private static final List<MirrorLogic.LookStep> sequence = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        loadConfig();

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            // /mirror ... (lamp sequences, origin, scale, landed, status, instafire, fire)
            dispatcher.register(ClientCommands.literal("mirror")
                .then(ClientCommands.argument("args", StringArgumentType.greedyString())
                    .executes(ctx -> {
                        String raw = StringArgumentType.getString(ctx, "args").trim();
                        String lower = raw.toLowerCase();
                        if (lower.startsWith("origin")) {
                            parseOriginCommand(raw);
                        } else if (lower.startsWith("scale")) {
                            parseScaleCommand(raw);
                        } else if (lower.startsWith("landed")) {
                            parseLandedCommand(raw);
                        } else if (lower.equals("status")) {
                            printStatus();
                        } else if (lower.equals("instafire")) {
                            handleInstaFireCommand();
                        } else if (lower.equals("fire")) {
                            handleFireCommand();
                        } else {
                            startMirrorSequence(raw);
                        }
                        return 1;
                    })
                )
            );

            // /fire : snap the view to yaw 3.9, pitch 33.9
            dispatcher.register(ClientCommands.literal("fire")
                .executes(ctx -> {
                    snapToFireAngle();
                    return 1;
                })
            );

            // /push <blocks> [blocksZ] : how far one batch moves the payload
            dispatcher.register(ClientCommands.literal("push")
                .executes(ctx -> {
                    printStatus();
                    return 1;
                })
                .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg(0.0001))
                    .executes(ctx -> {
                        double v = DoubleArgumentType.getDouble(ctx, "x");
                        setPush(v, v);
                        return 1;
                    })
                    .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg(0.0001))
                        .executes(ctx -> {
                            setPush(DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"));
                            return 1;
                        })
                    )
                )
            );

            // /flight <blocks> <time> : calibrate the impact timer (e.g. /flight 50 s.20)
            dispatcher.register(ClientCommands.literal("flight")
                .executes(ctx -> {
                    printFlight();
                    return 1;
                })
                .then(ClientCommands.literal("clear")
                    .executes(ctx -> {
                        flightModel.clear();
                        saveConfig();
                        say("§a[MirrorMod] Flight calibration cleared.");
                        return 1;
                    })
                )
                .then(ClientCommands.argument("blocks", DoubleArgumentType.doubleArg(0.0001))
                    .then(ClientCommands.argument("time", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            setFlight(DoubleArgumentType.getDouble(ctx, "blocks"),
                                StringArgumentType.getString(ctx, "time"));
                            return 1;
                        })
                    )
                )
            );

            // /margin <time> : extra time added to every timer (default 20 s)
            dispatcher.register(ClientCommands.literal("margin")
                .executes(ctx -> {
                    say("§b[MirrorMod] Timer margin: " + TimeParser.format(marginSeconds));
                    return 1;
                })
                .then(ClientCommands.argument("time", StringArgumentType.greedyString())
                    .executes(ctx -> {
                        setMargin(StringArgumentType.getString(ctx, "time"));
                        return 1;
                    })
                )
            );

            // /timer stop
            dispatcher.register(ClientCommands.literal("timer")
                .then(ClientCommands.literal("stop")
                    .executes(ctx -> {
                        timerActive = false;
                        impactShownUntilNanos = 0L;
                        say("§a[MirrorMod] Timer stopped.");
                        return 1;
                    })
                )
            );
        });

        ClientTickEvents.END_CLIENT_TICK.register(MirrorTrackerMod::onEndTick);

        // The timer sits right above the XP level number
        HudElementRegistry.attachElementAfter(
            VanillaHudElements.EXPERIENCE_LEVEL,
            Identifier.fromNamespaceAndPath("mirror_tracker", "impact_timer"),
            MirrorTrackerMod::renderTimer
        );

        // Reeling in (pulling back) a fishing rod named "nuke" runs /mirror fire
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (!world.isClientSide()) {
                return InteractionResult.PASS;
            }
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(Items.FISHING_ROD)) {
                String itemName = stack.getHoverName().getString();
                if (ROD_NAME.equalsIgnoreCase(itemName.trim()) && player.fishing != null) {
                    handleFireCommand();
                }
            }
            return InteractionResult.PASS;
        });
    }

    // ---------------------------------------------------------------- helpers

    private static void say(String message) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            player.sendSystemMessage(Component.literal(message));
        }
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(CONFIG_FILE);
    }

    private static void loadConfig() {
        Path path = configPath();
        if (!Files.exists(path)) return;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
            originX = Double.parseDouble(props.getProperty("originX", String.valueOf(originX)));
            originZ = Double.parseDouble(props.getProperty("originZ", String.valueOf(originZ)));
            scaleX = Double.parseDouble(props.getProperty("scaleX", String.valueOf(scaleX)));
            scaleZ = Double.parseDouble(props.getProperty("scaleZ", String.valueOf(scaleZ)));
            marginSeconds = Double.parseDouble(props.getProperty("marginSeconds", String.valueOf(marginSeconds)));
            flightModel = FlightModel.deserialize(props.getProperty("flight", ""));
        } catch (IOException | NumberFormatException ignored) {
            // keep defaults if the file is missing or broken
        }
    }

    private static void saveConfig() {
        Properties props = new Properties();
        props.setProperty("originX", String.valueOf(originX));
        props.setProperty("originZ", String.valueOf(originZ));
        props.setProperty("scaleX", String.valueOf(scaleX));
        props.setProperty("scaleZ", String.valueOf(scaleZ));
        props.setProperty("marginSeconds", String.valueOf(marginSeconds));
        props.setProperty("flight", flightModel.serialize());
        try (OutputStream out = Files.newOutputStream(configPath())) {
            props.store(out, "Mirror Tracker settings");
        } catch (IOException ignored) {
            // not fatal: settings just will not persist
        }
    }

    private static void printStatus() {
        say("§b[MirrorMod] Origin X=" + fmt(originX) + " Z=" + fmt(originZ)
            + " | Blocks per batch: X=" + fmt(scaleX) + " Z=" + fmt(scaleZ)
            + " | Timer margin " + TimeParser.format(marginSeconds));
    }

    private static void printFlight() {
        if (flightModel.isEmpty()) {
            say("§e[MirrorMod] No flight calibration yet. Example: /flight 50 s.20 (50 blocks takes 20 s)");
            return;
        }
        StringBuilder sb = new StringBuilder("§b[MirrorMod] Flight calibration:");
        for (double[] p : flightModel.points()) {
            sb.append(" ").append(fmt(p[0])).append(" blocks = ").append(TimeParser.format(p[1])).append(";");
        }
        say(sb.toString());
    }

    // --------------------------------------------------------------- commands

    private static void setPush(double x, double z) {
        scaleX = x;
        scaleZ = z;
        saveConfig();
        printStatus();
    }

    private static void setFlight(double blocks, String timeText) {
        OptionalDouble seconds = TimeParser.parseSeconds(timeText);
        if (seconds.isEmpty() || seconds.getAsDouble() <= 0.0) {
            say("§c[MirrorMod] Could not read the time '" + timeText
                + "'. Examples: s.20, 20s, m2, 2m30s, 1:30");
            return;
        }
        flightModel.put(blocks, seconds.getAsDouble());
        saveConfig();
        say("§a[MirrorMod] Saved: " + fmt(blocks) + " blocks takes " + TimeParser.format(seconds.getAsDouble()) + ".");
        printFlight();
    }

    private static void setMargin(String timeText) {
        OptionalDouble seconds = TimeParser.parseSeconds(timeText);
        if (seconds.isEmpty()) {
            say("§c[MirrorMod] Could not read the time '" + timeText + "'. Examples: s.20, 30s, m1");
            return;
        }
        marginSeconds = seconds.getAsDouble();
        saveConfig();
        say("§a[MirrorMod] Timer margin set to " + TimeParser.format(marginSeconds));
    }

    private static void snapToFireAngle() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        player.setYRot(FIRE_YAW);
        player.setXRot(FIRE_PITCH);
    }

    private static void handleInstaFireCommand() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        player.setYRot(-176.7f);
        player.setXRot(-68.5f);
        pendingInstaFireTicks = 1;
    }

    /** "/mirror origin X2113 Z2017", "/mirror origin 2113 2017" (decimals allowed). */
    private static void parseOriginCommand(String input) {
        String[] tokens = input.split("\\s+");

        if (tokens.length == 3) {
            try {
                double x = Double.parseDouble(tokens[1]);
                double z = Double.parseDouble(tokens[2]);
                originX = x;
                originZ = z;
            } catch (NumberFormatException ignored) {
                // fall through to the X/Z prefixed form below
            }
        }
        for (String token : tokens) {
            String upper = token.toUpperCase();
            try {
                if (upper.startsWith("X")) {
                    originX = Double.parseDouble(token.substring(1));
                } else if (upper.startsWith("Z")) {
                    originZ = Double.parseDouble(token.substring(1));
                }
            } catch (NumberFormatException ignored) {
                // ignore malformed token
            }
        }
        saveConfig();
        say("§a[MirrorMod] Origin nastaven na X: " + fmt(originX) + " Z: " + fmt(originZ));
    }

    /** "/mirror scale <blocksPerBatchX> <blocksPerBatchZ>" (same as /push). */
    private static void parseScaleCommand(String input) {
        String[] tokens = input.split("\\s+");
        if (tokens.length != 3) {
            say("§c[MirrorMod] Usage: /push <blocks per batch> [Z blocks per batch]");
            return;
        }
        try {
            double x = Double.parseDouble(tokens[1]);
            double z = Double.parseDouble(tokens[2]);
            if (x <= 0 || z <= 0) {
                say("§c[MirrorMod] Values must be above 0.");
                return;
            }
            setPush(x, z);
        } catch (NumberFormatException e) {
            say("§c[MirrorMod] Usage: /push 1");
        }
    }

    /**
     * "/mirror landed <x> <z>" after a shot: moves the origin by however far the
     * payload landed from where the mod planned, correcting a constant offset.
     */
    private static void parseLandedCommand(String input) {
        if (!hasShot) {
            say("§c[MirrorMod] Fire a shot first, then use /mirror landed <x> <z>.");
            return;
        }
        String[] tokens = input.split("\\s+");
        if (tokens.length != 3) {
            say("§c[MirrorMod] Usage: /mirror landed <x> <z>");
            return;
        }
        try {
            double landedX = Double.parseDouble(tokens[1]);
            double landedZ = Double.parseDouble(tokens[2]);
            double shiftX = landedX - plannedLandX;
            double shiftZ = landedZ - plannedLandZ;
            originX += shiftX;
            originZ += shiftZ;
            hasShot = false;
            saveConfig();
            say("§a[MirrorMod] Landed " + fmt(shiftX) + " / " + fmt(shiftZ)
                + " off plan (X / Z). Origin corrected to X=" + fmt(originX) + " Z=" + fmt(originZ));
        } catch (NumberFormatException e) {
            say("§c[MirrorMod] Usage: /mirror landed 2760 271");
        }
    }

    private static void handleFireCommand() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;

        HitResult hit = player.pick(TARGET_RANGE, 1.0f, false);
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
            say("§c[MirrorMod] No target block found in crosshair line!");
            return;
        }

        BlockPos target = blockHit.getBlockPos();
        double targetX = target.getX();
        double targetZ = target.getZ();

        String xLamps = MirrorLogic.lampsFor(targetX - originX, scaleX);
        String zLamps = MirrorLogic.lampsFor(targetZ - originZ, scaleZ);

        plannedLandX = MirrorLogic.plannedLanding(originX, targetX, scaleX);
        plannedLandZ = MirrorLogic.plannedLanding(originZ, targetZ, scaleZ);
        hasShot = true;

        say("§e[MirrorMod] Target: X=" + target.getX() + " Z=" + target.getZ()
            + " -> Executing: /mirror " + xLamps + " / " + zLamps
            + " | Planned landing X=" + fmt(plannedLandX) + " Z=" + fmt(plannedLandZ));
        startMirrorSequence(xLamps + " / " + zLamps);
        startImpactTimer(Math.hypot(targetX - originX, targetZ - originZ));
    }

    // ------------------------------------------------------------ impact timer

    private static void startImpactTimer(double distanceBlocks) {
        if (flightModel.isEmpty()) {
            say("§e[MirrorMod] No timer yet. Calibrate once: /flight <blocks> <time>, e.g. /flight 50 s.20");
            return;
        }
        double flight = flightModel.estimateSeconds(distanceBlocks);
        double total = flight + marginSeconds;
        timerEndNanos = System.nanoTime() + (long) (total * 1.0e9);
        timerActive = true;
        impactShownUntilNanos = 0L;
        say("§e[MirrorMod] Distance " + fmt(distanceBlocks) + " blocks: flight about "
            + TimeParser.format(flight) + " + " + TimeParser.format(marginSeconds)
            + " margin = " + TimeParser.format(total));
    }

    private static void renderTimer(GuiGraphicsExtractor graphics) {
        long now = System.nanoTime();
        String text;
        int color;

        if (timerActive) {
            double remaining = (timerEndNanos - now) / 1.0e9;
            if (remaining > 0.0) {
                text = "Impact in " + TimeParser.format(remaining);
                color = remaining <= 10.0 ? CommonColors.RED
                    : remaining <= 30.0 ? CommonColors.YELLOW
                    : CommonColors.WHITE;
            } else {
                timerActive = false;
                impactShownUntilNanos = now + 5_000_000_000L;
                text = "IMPACT";
                color = CommonColors.GREEN;
            }
        } else if (now < impactShownUntilNanos) {
            text = "IMPACT";
            color = CommonColors.GREEN;
        } else {
            return;
        }

        int x = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() - 47;
        graphics.centeredText(Minecraft.getInstance().font, text, x, y, color);
    }

    // ---------------------------------------------------------------- sequence

    private static void startMirrorSequence(String args) {
        sequence.clear();
        sequence.addAll(MirrorLogic.buildSequence(args));
        if (sequence.isEmpty()) return;
        currentStepIndex = 0;
        timerTicks = 0;
        isExecuting = true;
    }

    private static void onEndTick(Minecraft client) {
        if (pendingInstaFireTicks > 0) {
            pendingInstaFireTicks--;
            if (pendingInstaFireTicks == 0) {
                handleFireCommand();
            }
        }

        if (!isExecuting || client.player == null) return;

        timerTicks++;
        if (currentStepIndex < sequence.size()) {
            MirrorLogic.LookStep step = sequence.get(currentStepIndex);
            if (!step.isPause()) {
                client.player.setYRot(step.yaw());
                client.player.setXRot(step.pitch());
            }
            if (timerTicks >= step.durationTicks()) {
                timerTicks = 0;
                currentStepIndex++;
            }
        } else {
            isExecuting = false;
            currentStepIndex = 0;
            timerTicks = 0;
        }
    }
}
