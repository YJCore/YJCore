package yj.core.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.util.function.BiConsumer;

public final class BasicCommand implements CommandExecutor {
    private final BiConsumer<CommandSender, String[]> handler;

    public BasicCommand(BiConsumer<CommandSender, String[]> handler) {
        this.handler = handler;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        handler.accept(sender, args);
        return true;
    }
}
