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
public final class VaultHook implements RetryableHook {
    private final Logger logger;
    private Economy economy;
    private boolean absentWarned, notReadyWarned;

    public VaultHook(Logger logger) { this.logger = logger; }

    private Economy economy() {
        if (economy != null) return economy;
        // Audit sweep 1.1.1 (HIGH-1): the old one-shot `tried` latch is
        // gone — Vault absent, or Vault present but no economy provider
        // registered YET, are both TRANSIENT and retried on the next
        // call; only a live provider is cached. (This seam is a service
        // lookup, not reflection, so it never hard-fails.)
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.info("Vault not present (yet) - Justice player-balance money is OFF "
                        + "(treasury money still works); will retry.");
            }
            return null;
        }
        var rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null || rsp.getProvider() == null) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("Vault present but no economy provider registered yet - "
                        + "Justice player-balance money will retry.");
            }
            return null;
        }
        economy = rsp.getProvider();
        logger.info("Vault economy hooked - Justice player-balance money live.");
        return economy;
    }

    public boolean available() { return economy() != null; }

    @Override public String hookName() { return "Vault"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return economy != null; }
    @Override public boolean isHardFailed() { return false; }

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
