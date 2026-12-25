package ru.nosmiworld.tpagift;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class NosmiTpaGift extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private record TpaRequest(UUID senderId, long expiresAt) {}

    // targetUUID -> запрос от senderUUID
    private final Map<UUID, TpaRequest> incomingRequests = new HashMap<>();
    // senderUUID -> кому отправил targetUUID
    private final Map<UUID, UUID> outgoingTarget = new HashMap<>();

    private NamespacedKey giftItemKey;
    private final Set<String> giftLocations = new HashSet<>();

    // Текстура новогоднего красного подарка с золотым бантом (Base64)
    private static final String GIFT_TEXTURE = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNmNlZjlhYTE0ZTg4NDc3M2VhYzEzNGE1ZWU4YjA2YzM1N2I2Y2JkZjA5MzYxYjY1Y2E2Y2I0ZjYzY2U1In19fQ==";

    @Override
    public void onEnable() {
        saveDefaultConfig();
        giftItemKey = new NamespacedKey(this, "nosmi_gift_head");
        loadGifts();

        getServer().getPluginManager().registerEvents(this, this);
        for (String cmd : List.of("tpa", "tpaccept", "tpdeny", "tpacancel", "nosmigift")) {
            PluginCommand pc = getCommand(cmd);
            if (pc != null) {
                pc.setExecutor(this);
                pc.setTabCompleter(this);
            }
        }
    }

    private void loadGifts() {
        giftLocations.clear();
        giftLocations.addAll(getConfig().getStringList("placed-gifts"));
    }

    private void saveGifts() {
        getConfig().set("placed-gifts", new ArrayList<>(giftLocations));
        saveConfig();
    }

    private String locToStr(Location loc) {
        return loc.getWorld().getName() + ";" + loc.getBlockX() + ";" + loc.getBlockY() + ";" + loc.getBlockZ();
    }

    private ItemStack createGiftHead(int amount) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD, amount);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta != null) {
            PlayerProfile profile = Bukkit.createProfile(UUID.randomUUID(), "NosmiGift");
            profile.setProperty(new ProfileProperty("textures", GIFT_TEXTURE));
            meta.setPlayerProfile(profile);
            meta.setDisplayName(color("&c&l🎁 Новогодний Подарок &e(NosmiWorld)"));
            meta.setLore(List.of(
                    color("&7Поставьте этот блок на карту."),
                    color("&7Всего подарков для сбора: &e" + getConfig().getInt("gifts.total-required", 15)),
                    color("&8▸ &cСломать (ПКМ/ЛКМ в шифте) — удалить точку")
            ));
            meta.getPersistentDataContainer().set(giftItemKey, PersistentDataType.BYTE, (byte) 1);
            head.setItemMeta(meta);
        }
        return head;
    }

    @EventHandler
    public void onGiftPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        ItemStack item = e.getItemInHand();
        if (item.getType() != Material.PLAYER_HEAD || !item.hasItemMeta()) return;
        if (!item.getItemMeta().getPersistentDataContainer().has(giftItemKey, PersistentDataType.BYTE)) return;

        if (!p.hasPermission("nosmi.gift.admin")) {
            e.setCancelled(true);
            return;
        }

        int maxGifts = getConfig().getInt("gifts.total-required", 15);
        if (giftLocations.size() >= maxGifts) {
            e.setCancelled(true);
            p.sendMessage(color("&c[Подарки] Уже установлено максимум подарков (" + maxGifts + "/" + maxGifts + ")!"));
            return;
        }

        String key = locToStr(e.getBlockPlaced().getLocation());
        giftLocations.add(key);
        saveGifts();
        p.sendMessage(color("&a[Подарки] Новогодний подарок установлен! Всего на карте: &e" + giftLocations.size() + "/" + maxGifts));
    }

    @EventHandler
    public void onGiftBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        String key = locToStr(b.getLocation());
        if (!giftLocations.contains(key)) return;

        Player p = e.getPlayer();
        if (!p.hasPermission("nosmi.gift.admin")) {
            e.setCancelled(true);
            p.sendMessage(color("&c[Подарки] Нельзя сломать подарок! Нажмите по нему &eПКМ&c, чтобы забрать награду."));
            return;
        }

        giftLocations.remove(key);
        saveGifts();
        p.sendMessage(color("&e[Подарки] Точка подарка удалена. Осталось на карте: &f" + giftLocations.size()));
    }

    @EventHandler
    public void onGiftClick(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b == null) return;

        String key = locToStr(b.getLocation());
        if (!giftLocations.contains(key)) return;

        e.setCancelled(true);
        Player p = e.getPlayer();

        String path = "players." + p.getUniqueId() + ".collected";
        List<String> collected = new ArrayList<>(getConfig().getStringList(path));

        if (collected.contains(key)) {
            p.sendMessage(color("&c&l[Подарки] &fВы уже забирали этот подарок! Ищите остальные."));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        int totalReq = getConfig().getInt("gifts.total-required", 15);
        if (collected.size() >= totalReq) {
            p.sendMessage(color("&c&l[Подарки] &fВы уже собрали все &e" + totalReq + " &fподарков!"));
            return;
        }

        collected.add(key);
        getConfig().set(path, collected);
        saveConfig();

        int minN = getConfig().getInt("gifts.min-nosmiki", 450);
        int maxN = getConfig().getInt("gifts.max-nosmiki", 750);
        int reward = ThreadLocalRandom.current().nextInt(minN, maxN + 1);

        String cmd = getConfig().getString("gifts.nosmiki-command", "nosmiki дать %player% %amount%")
                .replace("%player%", p.getName())
                .replace("%amount%", String.valueOf(reward));
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);

        int count = collected.size();
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.3f);
        p.spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.7, 0.5), 15, 0.3, 0.3, 0.3);
        p.sendMessage(color("&c&l🎁 &fВы нашли подарок (&e" + count + "/" + totalReq + "&f) и получили &6+" + reward + " носмиков&f!"));

        // Если собрал последний (15-й) подарок
        if (count >= totalReq) {
            for (String fCmd : getConfig().getStringList("gifts.final-commands")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), fCmd.replace("%player%", p.getName()));
            }
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            p.sendTitle(color("&c&l❄ С НОВЫМ ГОДОМ! ❄"), color("&eВы собрали все 15 подарков!"), 10, 80, 20);
            p.sendMessage(color("&8&m                                                  "));
            p.sendMessage(color("  &c&l🎄 ПОЗДРАВЛЯЕМ С НОВЫМ ГОДОМ НА NOSMIWORLD! 🎄"));
            p.sendMessage(color("  &fВы нашли все &e15 из 15 &fновогодних подарков!"));
            p.sendMessage(color("  &fВаша финальная награда:"));
            p.sendMessage(color("   &8▸ &d&l3x Кейса PLATDK"));
            p.sendMessage(color("   &8▸ &6&l3,434 Носмиков"));
            p.sendMessage(color("  &7Пусть в новом году будет море лута и побед!"));
            p.sendMessage(color("&8&m                                                  "));
        }
    }
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmdName = command.getName().toLowerCase();

        if (cmdName.equals("nosmigift")) {
            if (args.length == 0) {
                sender.sendMessage(color("&c/nosmigift give <ник> [кол-во] &7- выдать голову-подарок"));
                sender.sendMessage(color("&c/nosmigift reset <ник|all> &7- сбросить собранные подарки"));
                return true;
            }
            if (args[0].equalsIgnoreCase("give") && args.length >= 2) {
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(color("&cИгрок не в сети!"));
                    return true;
                }
                int amount = args.length >= 3 ? Integer.parseInt(args[2]) : 1;
                target.getInventory().addItem(createGiftHead(amount));
                sender.sendMessage(color("&aВыдали &e" + amount + "x &aголову-подарок игроку &f" + target.getName()));
                return true;
            }
            if (args[0].equalsIgnoreCase("reset") && args.length >= 2) {
                if (args[1].equalsIgnoreCase("all")) {
                    getConfig().set("players", null);
                    saveConfig();
                    sender.sendMessage(color("&aСбор подарков сброшен для ВСЕХ игроков!"));
                    return true;
                }
                OfflinePlayer off = Bukkit.getOfflinePlayer(args[1]);
                getConfig().set("players." + off.getUniqueId() + ".collected", null);
                saveConfig();
                sender.sendMessage(color("&aСбор подарков сброшен для игрока &e" + args[1]));
                return true;
            }
            return true;
        }

        if (!(sender instanceof Player p)) {
            sender.sendMessage("Только для игроков.");
            return true;
        }

        switch (cmdName) {
            case "tpa" -> {
                if (args.length == 0) {
                    p.sendMessage(color("&6[ТП] &fИспользование: &e/tpa <ник>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[0]);
                if (target == null || !target.isOnline()) {
                    p.sendMessage(color("&c[ТП] Игрок &e" + args[0] + " &cне найден в сети!"));
                    return true;
                }
                if (target.equals(p)) {
                    p.sendMessage(color("&c[ТП] Нельзя отправить запрос самому себе!"));
                    return true;
                }

                // Удаляем старый исходящий запрос, если был
                UUID oldTarget = outgoingTarget.remove(p.getUniqueId());
                if (oldTarget != null) incomingRequests.remove(oldTarget);

                int expireSec = getConfig().getInt("tpa.expire-seconds", 60);
                incomingRequests.put(target.getUniqueId(), new TpaRequest(p.getUniqueId(), System.currentTimeMillis() + expireSec * 1000L));
                outgoingTarget.put(p.getUniqueId(), target.getUniqueId());

                // Сообщение отправителю с кнопкой [ОТМЕНИТЬ]
                Component cancelBtn = Component.text("[ОТМЕНИТЬ]", NamedTextColor.RED, TextDecoration.BOLD)
                        .hoverEvent(HoverEvent.showText(Component.text("Нажмите, чтобы отменить запрос", NamedTextColor.GRAY)))
                        .clickEvent(ClickEvent.runCommand("/tpacancel"));

                p.sendMessage(Component.text("▶ ", NamedTextColor.GOLD)
                        .append(Component.text("Запрос на телепортацию отправлен игроку ", NamedTextColor.WHITE))
                        .append(Component.text(target.getName() + " ", NamedTextColor.YELLOW))
                        .append(cancelBtn));

                // Сообщение получателю с кнопками [ПРИНЯТЬ] и [ОТКЛОНИТЬ]
                Component acceptBtn = Component.text("[ПРИНЯТЬ]", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .hoverEvent(HoverEvent.showText(Component.text("Принять запрос на телепортацию", NamedTextColor.GREEN)))
                        .clickEvent(ClickEvent.runCommand("/tpaccept"));

                Component denyBtn = Component.text("[ОТКЛОНИТЬ]", NamedTextColor.RED, TextDecoration.BOLD)
                        .hoverEvent(HoverEvent.showText(Component.text("Отклонить запрос", NamedTextColor.RED)))
                        .clickEvent(ClickEvent.runCommand("/tpdeny"));

                target.sendMessage(Component.text("▶ ", NamedTextColor.GOLD)
                        .append(Component.text("Игрок ", NamedTextColor.WHITE))
                        .append(Component.text(p.getName(), NamedTextColor.YELLOW))
                        .append(Component.text(" хочет телепортироваться к вам! ", NamedTextColor.WHITE))
                        .append(acceptBtn)
                        .append(Component.text(" "))
                        .append(denyBtn));
                target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.5f);
            }
            case "tpaccept" -> {
                TpaRequest req = incomingRequests.get(p.getUniqueId());
                if (req == null || System.currentTimeMillis() > req.expiresAt()) {
                    incomingRequests.remove(p.getUniqueId());
                    p.sendMessage(color("&c[ТП] У вас нет активных запросов на телепортацию!"));
                    return true;
                }
                incomingRequests.remove(p.getUniqueId());
                outgoingTarget.remove(req.senderId());

                Player requester = Bukkit.getPlayer(req.senderId());
                if (requester == null || !requester.isOnline()) {
                    p.sendMessage(color("&c[ТП] Игрок, отправивший запрос, вышел из игры."));
                    return true;
                }

                p.sendMessage(color("&a[ТП] Вы приняли запрос от игрока &e" + requester.getName()));
                int delay = getConfig().getInt("tpa.teleport-delay-seconds", 3);
                if (delay <= 0) {
                    requester.teleport(p.getLocation());
                    requester.sendMessage(color("&a[ТП] Вы телепортированы к &e" + p.getName()));
                } else {
                    requester.sendMessage(color("&a[ТП] Игрок &e" + p.getName() + " &aпринял запрос! Телепортация через &e" + delay + " сек."));
                    Bukkit.getScheduler().runTaskLater(this, () -> {
                        if (requester.isOnline() && p.isOnline()) {
                            requester.teleport(p.getLocation());
                            requester.playSound(requester.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                            requester.sendMessage(color("&a[ТП] Вы успешно телепортированы к &e" + p.getName()));
                        }
                    }, delay * 20L);
                }
            }
            case "tpdeny" -> {
                TpaRequest req = incomingRequests.remove(p.getUniqueId());
                if (req == null) {
                    p.sendMessage(color("&c[ТП] У вас нет активных запросов на телепортацию!"));
                    return true;
                }
                outgoingTarget.remove(req.senderId());
                p.sendMessage(color("&c[ТП] Вы отклонили запрос на телепортацию."));
                Player requester = Bukkit.getPlayer(req.senderId());
                if (requester != null && requester.isOnline()) {
                    requester.sendMessage(color("&c[ТП] Игрок &e" + p.getName() + " &cотклонил ваш запрос."));
                }
            }
            case "tpacancel" -> {
                UUID targetId = outgoingTarget.remove(p.getUniqueId());
                if (targetId == null) {
                    p.sendMessage(color("&c[ТП] У вас нет отправленных запросов!"));
                    return true;
                }
                incomingRequests.remove(targetId);
                p.sendMessage(color("&e[ТП] Вы отменили свой запрос на телепортацию."));
                Player target = Bukkit.getPlayer(targetId);
                if (target != null && target.isOnline()) {
                    target.sendMessage(color("&7[ТП] Игрок &e" + p.getName() + " &7отменил запрос на телепортацию."));
                }
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("nosmigift")) {
            if (args.length == 1) return List.of("give", "reset");
            if (args.length == 2 && args[0].equalsIgnoreCase("reset")) return List.of("all");
        }
        return null;
    }

    private String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }
}
