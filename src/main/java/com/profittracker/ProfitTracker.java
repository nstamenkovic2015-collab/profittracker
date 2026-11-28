package com.profittracker;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Profit Tracker (DonutSMP) - client side.
 *
 *   /start            remembers your balance (runs /bal for you)
 *   /start <amount>   or type your balance yourself, e.g. /start 1.5m
 *   /profit           how you're doing right now
 *   /stop             final result: PROFIT / LOSS / NO PROFIT
 *   /spent <amount> [what]    add a purchase by hand
 *   /earned <amount> [what]   add a sale by hand
 *   /profitlog        list everything tracked this session
 *
 * Purchases and sales that show up in chat are tracked automatically.
 * The final result always uses your real balance (start vs. end), so it's
 * right even if a purchase didn't show up in chat.
 */
public class ProfitTracker implements ClientModInitializer {

    private static final String P = "§6[Profit]§r ";

    private record Entry(double amount, String what) {}

    private enum Pending { NONE, START, CHECK, STOP }

    private static boolean active;
    private static double startBal = -1;
    private static final List<Entry> LOG = new ArrayList<>();
    private static Pending pending = Pending.NONE;
    private static long pendingSince;

    private static final String[] INCOME = {"sold", "you received", "received", "you earned", "earned", "deposited", "paid you"};
    private static final String[] EXPENSE = {"you bought", "bought", "purchased", "you paid", "you spent", "spent",
            "cost you", "you sent", "withdrew"};
    // "Name: message" / "Name » message" = a player talking, not a purchase
    private static final Pattern PLAYER_CHAT = Pattern.compile("^\\W*(\\[[^\\]]*\\]\\s*)*[A-Za-z0-9_]{3,16}\\s*[:»>]\\s");

    @Override
    public void onInitializeClient() {
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) onMessage(message.getString());
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (pending != Pending.NONE && System.currentTimeMillis() - pendingSince > 6000) {
                Pending p = pending;
                pending = Pending.NONE;
                say("§cCouldn't read your balance from /bal.");
                String cmd = p == Pending.START ? "/start" : (p == Pending.STOP ? "/stop" : "/profit");
                say("§7Type it yourself instead, e.g. §e" + cmd + " 1.5m");
            }
        });
        registerCommands();
    }

    // =================================================================== chat

    private static void onMessage(String text) {
        if (text == null || text.isBlank() || text.startsWith("[Profit]")) return;
        String lower = text.toLowerCase(Locale.ROOT);

        if (pending != Pending.NONE && looksLikeBalance(lower)) {
            double bal = Money.findAny(text);
            if (bal >= 0) {
                Pending p = pending;
                pending = Pending.NONE;
                onBalance(p, bal);
                return;
            }
        }

        if (!active || PLAYER_CHAT.matcher(text).find()) return;
        double amount = Money.findDollar(text);
        if (amount <= 0) return;

        int sign = 0;
        if (lower.contains("paid you")) sign = 1;
        else if (containsAny(lower, EXPENSE)) sign = -1;
        else if (containsAny(lower, INCOME)) sign = 1;
        if (sign == 0) return;

        String what = text.length() > 48 ? text.substring(0, 48) + "..." : text;
        LOG.add(new Entry(sign * amount, what));
        String line = (sign < 0 ? "§c-" : "§a+") + Money.fmt(amount).replace("-", "")
                + " §7(" + (sign < 0 ? "spent" : "earned") + ")  §8running: " + colored(tracked());
        say(line);
    }

    private static boolean looksLikeBalance(String lower) {
        return lower.contains("bal") || lower.contains("you have") || lower.contains("money") || lower.contains("purse")
                || (lower.contains("$") && lower.length() < 60 && !containsAny(lower, EXPENSE) && !containsAny(lower, INCOME));
    }

    private static boolean containsAny(String s, String[] words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    // =================================================================== balance + results

    private static void requestBalance(Pending p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            say("§cJoin a server first.");
            return;
        }
        pending = p;
        pendingSince = System.currentTimeMillis();
        mc.getConnection().sendCommand("bal");
    }

    private static void onBalance(Pending p, double bal) {
        switch (p) {
            case START -> begin(bal);
            case CHECK -> result(bal, false);
            case STOP -> result(bal, true);
            default -> {}
        }
    }

    private static void begin(double bal) {
        active = true;
        startBal = bal;
        LOG.clear();
        say("§aStarted! §7Start balance: §f" + Money.fmt(bal));
        say("§7Go buy, craft and sell. §e/profit§7 to check, §e/stop§7 when you're done.");
    }

    private static void result(double now, boolean end) {
        if (!active || startBal < 0) {
            say("§cNo session yet - type §e/start§c first.");
            return;
        }
        double diff = now - startBal;
        double spent = 0, earned = 0;
        for (Entry e : LOG) {
            if (e.amount() < 0) spent -= e.amount();
            else earned += e.amount();
        }
        say("§7------ " + (end ? "Final result" : "So far") + " ------");
        say("§7Start: §f" + Money.fmt(startBal) + "   §7Now: §f" + Money.fmt(now));
        if (spent > 0 || earned > 0) {
            say("§7Spent: §c" + Money.fmt(spent) + "   §7Earned: §a" + Money.fmt(earned));
        }
        if (Math.abs(diff) < 0.5) {
            say("§7§lNO PROFIT §7- you broke even.");
        } else if (diff > 0) {
            String roi = spent > 0 ? String.format(Locale.ROOT, "  §7(%.0f%% on what you spent)", diff / spent * 100) : "";
            say("§a§lPROFIT +" + Money.fmt(diff) + roi);
        } else {
            say("§c§lLOSS " + Money.fmt(diff) + " §7- you lost money.");
        }
        double other = diff - (earned - spent);
        if ((spent > 0 || earned > 0) && Math.abs(other) > Math.max(1, Math.abs(diff) * 0.02)) {
            say("§8(" + Money.fmt(other) + " changed without a chat message - e.g. a shop menu)");
        }
        if (end) {
            active = false;
            say("§7Session ended. §e/start§7 to begin a new one.");
        }
    }

    private static double tracked() {
        double t = 0;
        for (Entry e : LOG) t += e.amount();
        return t;
    }

    private static String colored(double v) {
        if (v > 0) return "§a+" + Money.fmt(v);
        if (v < 0) return "§c" + Money.fmt(v);
        return "§7$0";
    }

    // =================================================================== commands

    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> {
            dispatcher.register(ClientCommandManager.literal("start")
                    .executes(c -> { requestBalance(Pending.START); return say(c, "§7Checking your balance..."); })
                    .then(ClientCommandManager.argument("balance", StringArgumentType.greedyString())
                            .executes(c -> withAmount(c, "balance", ProfitTracker::begin))));

            dispatcher.register(ClientCommandManager.literal("profit")
                    .executes(c -> {
                        if (!active) return say(c, "§cNo session yet - type §e/start§c first.");
                        requestBalance(Pending.CHECK);
                        return say(c, "§7Checking your balance...");
                    })
                    .then(ClientCommandManager.argument("balance", StringArgumentType.greedyString())
                            .executes(c -> withAmount(c, "balance", b -> result(b, false)))));

            dispatcher.register(ClientCommandManager.literal("stop")
                    .executes(c -> {
                        if (!active) return say(c, "§cNo session running.");
                        requestBalance(Pending.STOP);
                        return say(c, "§7Checking your balance...");
                    })
                    .then(ClientCommandManager.argument("balance", StringArgumentType.greedyString())
                            .executes(c -> withAmount(c, "balance", b -> result(b, true)))));

            dispatcher.register(ClientCommandManager.literal("spent")
                    .then(ClientCommandManager.argument("amount", StringArgumentType.greedyString())
                            .executes(c -> manual(c, -1))));
            dispatcher.register(ClientCommandManager.literal("earned")
                    .then(ClientCommandManager.argument("amount", StringArgumentType.greedyString())
                            .executes(c -> manual(c, 1))));

            dispatcher.register(ClientCommandManager.literal("profitlog").executes(c -> {
                if (LOG.isEmpty()) return say(c, "Nothing tracked yet.");
                say(c, "This session:");
                for (Entry e : LOG) {
                    c.getSource().sendFeedback(Component.literal(
                            (e.amount() < 0 ? "§c" : "§a+") + Money.fmt(e.amount()) + " §7" + e.what()));
                }
                c.getSource().sendFeedback(Component.literal("§7Total: " + colored(tracked())));
                return 1;
            }));
        });
    }

    private interface AmountAction { void run(double amount); }

    private static int withAmount(CommandContext<FabricClientCommandSource> c, String arg, AmountAction action) {
        double v = Money.parse(StringArgumentType.getString(c, arg).split("\\s+")[0]);
        if (v < 0) return say(c, "§cThat isn't a number. Try 500, 1.5k, 2m...");
        action.run(v);
        return 1;
    }

    private static int manual(CommandContext<FabricClientCommandSource> c, int sign) {
        if (!active) return say(c, "§cType §e/start§c first.");
        String[] parts = StringArgumentType.getString(c, "amount").trim().split("\\s+", 2);
        double v = Money.parse(parts[0]);
        if (v <= 0) return say(c, "§cThat isn't a number. Try 500, 1.5k, 2m...");
        String what = parts.length > 1 ? parts[1] : (sign < 0 ? "added by hand (spent)" : "added by hand (earned)");
        LOG.add(new Entry(sign * v, what));
        return say(c, (sign < 0 ? "§c-" : "§a+") + Money.fmt(v).replace("-", "")
                + " §7" + what + "  §8running: " + colored(tracked()));
    }

    // =================================================================== output

    private static int say(CommandContext<FabricClientCommandSource> c, String msg) {
        c.getSource().sendFeedback(Component.literal(P + msg));
        return 1;
    }

    private static void say(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui != null) mc.gui.getChat().addMessage(Component.literal(P + msg));
    }
}
