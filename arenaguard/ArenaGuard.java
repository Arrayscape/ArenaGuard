package arenaguard;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.SideEffectSet;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Stops players, fire and explosions from damaging the minigame arenas listed in config.yml.
 * The minigame plugins change blocks directly (not through these events), so games still work.
 * Ops in creative mode can still edit the arenas, and /resetarena re-pastes an arena's schematic.
 */
public final class ArenaGuard extends JavaPlugin implements Listener {

    private record Region(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        boolean contains(Location loc) {
            return loc.getWorld() != null && loc.getWorld().getName().equals(this.world)
                    && loc.getBlockX() >= this.minX && loc.getBlockX() <= this.maxX
                    && loc.getBlockY() >= this.minY && loc.getBlockY() <= this.maxY
                    && loc.getBlockZ() >= this.minZ && loc.getBlockZ() <= this.maxZ;
        }
    }

    /** How to rebuild an arena: which schematic, where to paste it, and whether its base sits on the ground. */
    private record Reset(String schematic, int x, int y, int z, boolean fillGround) {
    }

    private final List<Region> regions = new ArrayList<>();
    private final Map<String, Region> regionsByName = new LinkedHashMap<>();
    private final Map<String, Reset> resets = new LinkedHashMap<>();

    @Override
    public void onEnable() {
        this.saveDefaultConfig();
        ConfigurationSection section = this.getConfig().getConfigurationSection("arenas");
        if (section != null) {
            for (String name : section.getKeys(false)) {
                ConfigurationSection arena = section.getConfigurationSection(name);
                List<Integer> min = arena.getIntegerList("min");
                List<Integer> max = arena.getIntegerList("max");
                Region region = new Region(arena.getString("world", "world"),
                        Math.min(min.get(0), max.get(0)), Math.min(min.get(1), max.get(1)), Math.min(min.get(2), max.get(2)),
                        Math.max(min.get(0), max.get(0)), Math.max(min.get(1), max.get(1)), Math.max(min.get(2), max.get(2)));
                this.regions.add(region);
                this.regionsByName.put(name.toLowerCase(Locale.ROOT), region);
                List<Integer> paste = arena.getIntegerList("paste");
                if (arena.isString("schematic") && paste.size() == 3) {
                    this.resets.put(name.toLowerCase(Locale.ROOT), new Reset(arena.getString("schematic"),
                            paste.get(0), paste.get(1), paste.get(2), arena.getBoolean("fill-ground", false)));
                }
            }
        }
        this.getServer().getPluginManager().registerEvents(this, this);
        this.getLogger().info("Protecting " + this.regions.size() + " arena(s): " + String.join(", ", section == null ? List.of() : section.getKeys(false)));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equalsIgnoreCase("force"))) {
            return false;
        }
        String target = args[0].toLowerCase(Locale.ROOT);
        boolean force = args.length == 2;
        if (!target.equals("all")) {
            this.resetOne(sender, target, force);
            return true;
        }
        // one arena every 2 seconds, so the server never stalls for all of them at once
        List<String> names = new ArrayList<>(this.resets.keySet());
        sender.sendMessage("Resetting " + names.size() + " arenas, one every 2 seconds...");
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            Bukkit.getScheduler().runTaskLater(this, () -> this.resetOne(sender, name, force), i * 40L);
        }
        return true;
    }

    private void resetOne(CommandSender sender, String name, boolean force) {
        Reset reset = this.resets.get(name);
        if (reset == null) {
            sender.sendMessage("Unknown arena '" + name + "'. Arenas: " + String.join(", ", this.resets.keySet()) + ", all");
            return;
        }
        // re-pasting under players would trap them in blocks or wreck a running game
        List<String> inside = new ArrayList<>();
        for (org.bukkit.entity.Player player : Bukkit.getOnlinePlayers()) {
            if (this.regionsByName.get(name).contains(player.getLocation())) {
                inside.add(player.getName());
            }
        }
        if (!inside.isEmpty() && !force) {
            sender.sendMessage("Not resetting " + name + ": players inside (" + String.join(", ", inside)
                    + "). Move them out, or use /resetarena " + name + " force.");
            return;
        }
        try {
            long start = System.nanoTime();
            int blocks = this.paste(name, reset);
            sender.sendMessage("Reset " + name + " (" + blocks + " blocks, " + (System.nanoTime() - start) / 1_000_000 + " ms).");
        } catch (Exception e) {
            sender.sendMessage("Could not reset " + name + ": " + e.getMessage());
            this.getLogger().warning("Reset of " + name + " failed: " + e);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(this.resets.keySet());
            options.add("all");
            return options;
        }
        return args.length == 2 ? List.of("force") : List.of();
    }

    private int paste(String name, Reset reset) throws Exception {
        File file = new File(Bukkit.getPluginManager().getPlugin("WorldEdit").getDataFolder(), "schematics/" + reset.schematic());
        ClipboardFormat format = ClipboardFormats.findByFile(file);
        if (format == null) {
            throw new IllegalStateException("schematic " + reset.schematic() + " not found");
        }
        Clipboard clipboard;
        try (ClipboardReader reader = format.getReader(new FileInputStream(file))) {
            clipboard = reader.read();
        }
        World world = Bukkit.getWorld(this.regionsByName.get(name).world());
        BlockVector3 to = BlockVector3.at(reset.x(), reset.y(), reset.z());
        try (EditSession session = WorldEdit.getInstance().newEditSession(BukkitAdapter.adapt(world))) {
            // skip neighbour/physics updates (the slow part, and it would make concrete powder fall); keep lighting
            session.setSideEffectApplier(SideEffectSet.defaults()
                    .with(SideEffect.NEIGHBORS, SideEffect.State.OFF)
                    .with(SideEffect.UPDATE, SideEffect.State.OFF));
            Operations.complete(new ClipboardHolder(clipboard).createPaste(session).to(to).ignoreAirBlocks(false).build());
        }
        // the schematic's empty corners would otherwise leave holes in the grass the arena stands on
        BlockVector3 min = clipboard.getRegion().getMinimumPoint().subtract(clipboard.getOrigin()).add(to);
        BlockVector3 max = clipboard.getRegion().getMaximumPoint().subtract(clipboard.getOrigin()).add(to);
        if (reset.fillGround()) {
            for (int x = min.x(); x <= max.x(); x++) {
                for (int z = min.z(); z <= max.z(); z++) {
                    if (world.getBlockAt(x, min.y(), z).getType() == Material.AIR) {
                        world.getBlockAt(x, min.y(), z).setType(Material.GRASS_BLOCK, false);
                    }
                }
            }
        }
        return (int) clipboard.getRegion().getVolume();
    }

    private boolean isProtected(Location loc) {
        for (Region region : this.regions) {
            if (region.contains(loc)) {
                return true;
            }
        }
        return false;
    }

    private boolean canEdit(Player player) {
        return player != null && player.getGameMode() == GameMode.CREATIVE && player.hasPermission("arenaguard.bypass");
    }

    // LOWEST so ArenaSpleef (which runs at LOW) can still allow breaking floor blocks during a Spleef game
    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        if (this.isProtected(event.getBlock().getLocation()) && !this.canEdit(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (this.isProtected(event.getBlock().getLocation()) && !this.canEdit(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (this.isProtected(event.getBlock().getLocation()) && !this.canEdit(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (this.isProtected(event.getBlock().getLocation()) && !this.canEdit(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (this.isProtected(event.getBlock().getLocation()) && !this.canEdit(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (this.isProtected(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    // keeps the TNT Run floors from being lit with flint and steel, fire arrows or redstone
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTntPrime(TNTPrimeEvent event) {
        if (this.isProtected(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(block -> this.isProtected(block.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(block -> this.isProtected(block.getLocation()));
    }

    // snow layers and ice next to the arena lights would otherwise slowly melt
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFade(BlockFadeEvent event) {
        Material type = event.getBlock().getType();
        if ((type == Material.SNOW || type == Material.ICE) && this.isProtected(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    // endermen picking up TNT and similar; falling blocks are left alone so they can still land
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (event.getEntityType() != EntityType.FALLING_BLOCK && !(event.getEntity() instanceof Player)
                && this.isProtected(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }
}
