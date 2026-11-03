package codes.kooper.blockify.models;

import lombok.Getter;
import lombok.Setter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Setter
@Getter
public class Audience {
    private boolean arePlayersHidden;
    private final Set<UUID> players;
    private final Map<UUID, Float> miningSpeeds;

    public static Audience empty() {
        return new Audience(ConcurrentHashMap.newKeySet(), false);
    }

    public static Audience fromPlayers(Set<Player> players) {
        return new Audience(toConcurrent(players.stream().map(Player::getUniqueId).collect(Collectors.toSet())), false);
    }

    public static Audience fromUUIDs(Set<UUID> players) {
        return new Audience(toConcurrent(players), false);
    }

    public static Audience fromPlayers(Set<Player> players, boolean arePlayersHidden) {
        return new Audience(toConcurrent(players.stream().map(Player::getUniqueId).collect(Collectors.toSet())), arePlayersHidden);
    }

    public static Audience fromUUIDs(Set<UUID> players, boolean arePlayersHidden) {
        return new Audience(toConcurrent(players), arePlayersHidden);
    }

    private static Set<UUID> toConcurrent(Set<UUID> players) {
        Set<UUID> set = ConcurrentHashMap.newKeySet();
        set.addAll(players);
        return set;
    }

    private Audience(Set<UUID> players, boolean arePlayersHidden) {
        this.players = players;
        this.arePlayersHidden = arePlayersHidden;
        this.miningSpeeds = new ConcurrentHashMap<>();
    }

    public Set<UUID> addPlayer(Player player) {
        return addPlayer(player.getUniqueId());
    }

    public Set<UUID> addPlayer(UUID player) {
        players.add(player);
        return players;
    }

    public Set<UUID> removePlayer(Player player) {
        return removePlayer(player.getUniqueId());
    }

    public Set<UUID> removePlayer(UUID player) {
        players.remove(player);
        return players;
    }

    public Set<Player> getOnlinePlayers() {
        Set<Player> onlinePlayers = new HashSet<>();
        for (UUID player : players) {
            Player p = Bukkit.getPlayer(player);
            if (p != null && p.isOnline()) {
                onlinePlayers.add(p);
            }
        }
        return onlinePlayers;
    }

    public void setMiningSpeed(Player player, float speed) {
        setMiningSpeed(player.getUniqueId(), speed);
    }

    public void setMiningSpeed(UUID player, float speed) {
        if (speed < 0 || speed == 1) {
            Bukkit.getLogger().warning("Invalid mining speed for player " + player + ": " + speed);
            return;
        }
        miningSpeeds.put(player, speed);
    }

    public void resetMiningSpeed(Player player) {
        resetMiningSpeed(player.getUniqueId());
    }

    public void resetMiningSpeed(UUID player) {
        miningSpeeds.remove(player);
    }

    public float getMiningSpeed(Player player) {
        return getMiningSpeed(player.getUniqueId());
    }

    public float getMiningSpeed(UUID player) {
        return miningSpeeds.getOrDefault(player, 1f);
    }
}
