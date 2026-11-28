package com.argutus.justice.hook;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.UUID;
import java.util.logging.Logger;

/**
 * Vault economy (softdepend) — player-balance money for Justice: fines,
 * bail, bounties, commutation purchases and wrongful-conviction
 * compensation that land on a player rather than a faction treasury.
 * House pattern from ArgutusFaith. Offline-player safe throughout
 * (Bukkit.getOfflinePlayer), so offline prisoners can still be fined,
 * bailed and compensated. Without Vault, available() is false,
 * balances read 0 and money moves report false — treasury-side flows
 * (FactionsHook) still work.
 */
public final class VaultHook {
    private final Logger logger;
    private Economy economy;
    private boolean tried;

    public VaultHook(Logger logger) { this.logger = logger; }

    private Economy economy() {
        if (tried) return economy;
        tried = true;
        if (Bukkit.getPluginManager().getPlugin("Vault") != null) {
            var rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
            if (rsp != null) economy = rsp.getProvider();
        }
        if (economy == null) logger.info("Vault economy not present - Justice player-balance money is OFF (treasury money still works).");
        return economy;
    }

    public boolean available() { return economy() != null; }

    public double balance(UUID player) {
        Economy e = economy();
        if (e == null || player == null) return 0;
        OfflinePlayer p = Bukkit.getOfflinePlayer(player);
        return e.getBalance(p);
    }

    public boolean withdraw(UUID player, double amount) {
        Economy e = economy();
        if (e == null || player == null || amount <= 0) return false;
        OfflinePlayer p = Bukkit.getOfflinePlayer(player);
        if (e.getBalance(p) < amount) return false;
        return e.withdrawPlayer(p, amount).transactionSuccess();
    }

    public boolean deposit(UUID player, double amount) {
        Economy e = economy();
        if (e == null || player == null || amount <= 0) return false;
        return e.depositPlayer(Bukkit.getOfflinePlayer(player), amount).transactionSuccess();
    }
}
