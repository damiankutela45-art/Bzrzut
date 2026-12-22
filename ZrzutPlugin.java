import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class ZrzutPlugin extends JavaPlugin implements Listener {

    // Z jakiej wysokości nad celem startuje skrzynka (w blokach)
    private static final int WYSOKOSC = 150;

    private final List<Drop> drops = new ArrayList<>();
    private int sekundy = 0;

    private static class Drop {
        String world;
        int x, y, z, total, left;
        ItemStack[] items;
        ItemDisplay chest;
        TextDisplay timer;
        BossBar bar;

        String kordy() { return "X: " + x + " Y: " + y + " Z: " + z; }
    }

    private static class Gui implements InventoryHolder {
        Inventory inv;
        Location cel;
        int minuty;
        @Override public Inventory getInventory() { return inv; }
    }

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        load();
        getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        // Otwarte GUI: oddaj przedmioty adminowi
        for (Player p : Bukkit.getOnlinePlayers()) {
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top.getHolder() instanceof Gui) {
                for (ItemStack i : top.getContents()) {
                    if (i == null) continue;
                    p.getInventory().addItem(i).values()
                            .forEach(r -> p.getWorld().dropItem(p.getLocation(), r));
                }
                top.clear();
                p.closeInventory();
            }
        }
        save();
        for (Drop d : drops) removeVisuals(d);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Tej komendy może użyć tylko gracz.");
            return true;
        }
        int min;
        try {
            min = args.length == 1 ? Integer.parseInt(args[0]) : 0;
        } catch (NumberFormatException e) {
            min = 0;
        }
        if (min < 1 || min > 60) {
            p.sendMessage(color("&cUżycie: /bzrzut <1-60>"));
            return true;
        }
        Block b = p.getLocation().getBlock();
        if (zajete(b)) {
            p.sendMessage(color("&cW tym miejscu już leci zrzut!"));
            return true;
        }
        Gui gui = new Gui();
        gui.cel = b.getLocation();
        gui.minuty = min;
        gui.inv = Bukkit.createInventory(gui, 27, color("&4&lZrzut Zaopatrzenia"));
        p.openInventory(gui.inv);
        return true;
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Gui gui)) return;
        Player p = (Player) e.getPlayer();
        if (e.getInventory().isEmpty()) {
            p.sendMessage(color("&cSkrzynka jest pusta, zrzut anulowany."));
            return;
        }
        ItemStack[] items = e.getInventory().getContents().clone();
        e.getInventory().clear();
        if (zajete(gui.cel.getBlock())) {
            for (ItemStack i : items) {
                if (i != null) p.getInventory().addItem(i).values()
                        .forEach(r -> p.getWorld().dropItem(p.getLocation(), r));
            }
            p.sendMessage(color("&cW tym miejscu już leci zrzut!"));
            return;
        }

        Drop d = new Drop();
        d.world = gui.cel.getWorld().getName();
        d.x = gui.cel.getBlockX();
        d.y = gui.cel.getBlockY();
        d.z = gui.cel.getBlockZ();
        d.total = d.left = gui.minuty * 60;
        d.items = items;
        drops.add(d);
        update(d);
        save();

        String czas = gui.minuty + " " + odmiana(gui.minuty);
        Bukkit.broadcast(color("&bZrzut Zaopatrzenia &7Pojawił Się Na Kordynatach &4&l" + d.kordy()
                + " &7&l Zrzut Otworzy Się Za &6&l" + czas + "!"));
        ryk();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        for (Drop d : drops) if (d.bar != null) d.bar.addPlayer(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (zajete(e.getBlock())) e.setCancelled(true);
    }

    private boolean zajete(Block b) {
        for (Drop d : drops) {
            if (d.world.equals(b.getWorld().getName())
                    && d.x == b.getX() && d.y == b.getY() && d.z == b.getZ()) return true;
        }
        return false;
    }

    private void tick() {
        for (Drop d : new ArrayList<>(drops)) {
            if (Bukkit.getWorld(d.world) == null) continue;
            d.left--;
            if (d.left <= 0) land(d);
            else update(d);
        }
        if (++sekundy % 10 == 0 && !drops.isEmpty()) save();
    }

    // Tworzy lub przesuwa spadającą skrzynkę, licznik i bossbar
    private void update(Drop d) {
        World w = Bukkit.getWorld(d.world);
        if (w == null) return;
        w.addPluginChunkTicket(d.x >> 4, d.z >> 4, this);

        double start = Math.max(0, Math.min(WYSOKOSC, w.getMaxHeight() - 3 - d.y));
        double y = d.y + start * d.left / d.total;
        Location skrzynka = new Location(w, d.x + 0.5, y + 0.5, d.z + 0.5);
        Location napis = new Location(w, d.x + 0.5, y + 1.4, d.z + 0.5);

        if (d.chest == null || !d.chest.isValid()) {
            d.chest = w.spawn(skrzynka, ItemDisplay.class, e -> {
                e.setItemStack(new ItemStack(Material.CHEST));
                e.setPersistent(false);
                e.setTeleportDuration(20);
                e.setViewRange(5f);
            });
        } else {
            d.chest.teleport(skrzynka);
        }

        if (d.timer == null || !d.timer.isValid()) {
            d.timer = w.spawn(napis, TextDisplay.class, e -> {
                e.setPersistent(false);
                e.setTeleportDuration(20);
                e.setViewRange(5f);
                e.setBillboard(Display.Billboard.CENTER);
            });
        } else {
            d.timer.teleport(napis);
        }
        d.timer.text(color(String.format("&c&l%02d:%02d", d.left / 60, d.left % 60)));

        if (d.bar == null) {
            d.bar = Bukkit.createBossBar(ChatColor.translateAlternateColorCodes('&',
                    "&4&lZrzut Zaopatrzenia &7- &6" + d.kordy()), BarColor.RED, BarStyle.SOLID);
            Bukkit.getOnlinePlayers().forEach(d.bar::addPlayer);
        }
        d.bar.setProgress(Math.max(0, Math.min(1, (double) d.left / d.total)));
    }

    private void land(Drop d) {
        World w = Bukkit.getWorld(d.world);
        Block b = w.getBlockAt(d.x, d.y, d.z);
        b.getChunk().load();
        b.setType(Material.CHEST, false);
        ((Chest) b.getState()).getBlockInventory().setContents(d.items);

        removeVisuals(d);
        drops.remove(d);
        boolean innyWChunku = drops.stream().anyMatch(o ->
                o.world.equals(d.world) && o.x >> 4 == d.x >> 4 && o.z >> 4 == d.z >> 4);
        if (!innyWChunku) w.removePluginChunkTicket(d.x >> 4, d.z >> 4, this);
        save();

        Bukkit.broadcast(color("&4&lZrzut Zaopatrzenia &7Został Otwarty!"));
        ryk();
    }

    private void removeVisuals(Drop d) {
        if (d.chest != null) d.chest.remove();
        if (d.timer != null) d.timer.remove();
        if (d.bar != null) d.bar.removeAll();
    }

    private void ryk() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1f, 1f);
        }
    }

    private static Component color(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s);
    }

    private static String odmiana(int n) {
        if (n == 1) return "Minutę";
        if (n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14)) return "Minuty";
        return "Minut";
    }

    // Zapis, żeby zrzuty przetrwały restart serwera
    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        int i = 0;
        for (Drop d : drops) {
            String k = "drops." + i++ + ".";
            yml.set(k + "world", d.world);
            yml.set(k + "x", d.x);
            yml.set(k + "y", d.y);
            yml.set(k + "z", d.z);
            yml.set(k + "total", d.total);
            yml.set(k + "left", d.left);
            yml.set(k + "items", Arrays.asList(d.items));
        }
        try {
            yml.save(new File(getDataFolder(), "drops.yml"));
        } catch (IOException e) {
            getLogger().severe("Nie można zapisać drops.yml: " + e.getMessage());
        }
    }

    private void load() {
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "drops.yml"));
        ConfigurationSection all = yml.getConfigurationSection("drops");
        if (all == null) return;
        for (String key : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(key);
            Drop d = new Drop();
            d.world = s.getString("world");
            d.x = s.getInt("x");
            d.y = s.getInt("y");
            d.z = s.getInt("z");
            d.total = s.getInt("total");
            d.left = s.getInt("left");
            d.items = s.getList("items").toArray(new ItemStack[0]);
            drops.add(d);
        }
    }
}
