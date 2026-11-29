package space.gorogoro.ipaddresslogger;

import java.io.File;
import java.net.InetSocketAddress;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public class IpAddressLogger extends JavaPlugin implements Listener {

  // "IP UUID 名前" の記録済み行。メインスレッドで追加し、書き込みスレッドで読む
  private final Set<String> entries = ConcurrentHashMap.newKeySet();
  // 書き込み予約が既にあれば、追加の予約をしない（連続ログイン時にまとめて1回書く）
  private final AtomicBoolean savePending = new AtomicBoolean(false);
  private ExecutorService writer;
  private File configFile;

  @Override
  public void onEnable() {
    try {
      if (!getDataFolder().exists()) {
        getDataFolder().mkdirs();
      }
      configFile = new File(getDataFolder(), "config.yml");
      if (!configFile.exists()) {
        saveDefaultConfig();
      }
      // 起動時に1回だけ読み込む（以後はメモリ上の Set で重複判定）
      // 読み込みに失敗したまま保存すると既存の記録を消してしまうので、失敗時は保存しない
      YamlConfiguration current = new YamlConfiguration();
      current.load(configFile);
      entries.addAll(current.getStringList("list"));
      writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "IpAddressLogger-writer");
        t.setDaemon(true);
        return t;
      });
      getServer().getPluginManager().registerEvents(this, this);
      getLogger().info("Loaded " + entries.size() + " entries.");
    } catch (Exception e) {
      getLogger().log(Level.SEVERE, "Failed to load " + configFile + ". Recording is disabled.", e);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onPlayerJoinEvent(PlayerJoinEvent event) {
    try {
      Player player = event.getPlayer();
      InetSocketAddress address = player.getAddress();
      if (address == null || address.getAddress() == null) {
        return;
      }
      String ipAddress = address.getAddress().getHostAddress();
      String line = String.format("%s %s %s", ipAddress, player.getUniqueId(), player.getName());
      // 既知の組み合わせなら何もしない（大半のログインはここで終わる）
      if (entries.add(line)) {
        requestSave();
      }
    } catch (Exception e) {
      getLogger().log(Level.WARNING, "Failed to record join", e);
    }
  }

  private void requestSave() {
    if (writer == null || writer.isShutdown()) {
      return;
    }
    if (savePending.compareAndSet(false, true)) {
      writer.execute(this::writeFile);
    }
  }

  // 書き込みスレッドで実行。メインスレッドを止めない
  private void writeFile() {
    savePending.set(false);
    try {
      List<String> snapshot = new ArrayList<>(entries);
      Collections.sort(snapshot);
      YamlConfiguration yaml = new YamlConfiguration();
      yaml.set("list", snapshot);
      File tmp = new File(getDataFolder(), "config.yml.tmp");
      yaml.save(tmp);
      // 書きかけのファイルが残らないよう、一時ファイルから置き換える
      try {
        Files.move(tmp.toPath(), configFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tmp.toPath(), configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
      }
    } catch (Exception e) {
      getLogger().log(Level.WARNING, "Failed to save " + configFile, e);
    }
  }

  @Override
  public void onDisable() {
    if (writer != null) {
      writer.shutdown();
      // shutdown() 後も予約済みの書き込みは実行されるので、終わるまで待つ
      // （待ち切れなかった場合に同期で書き直すと、書き込みスレッドと同じ一時ファイルを奪い合うので行わない）
      try {
        if (!writer.awaitTermination(30, TimeUnit.SECONDS)) {
          getLogger().warning("Writer did not finish within 30 seconds. The last entries may not be saved.");
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
