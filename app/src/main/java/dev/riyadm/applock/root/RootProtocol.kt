package dev.riyadm.applock.root

/**
 * The lines the app and its root helper ([RootHelperMain]) exchange over the pipes of the `su`
 * process. Every line starts with [PREFIX]; anything else (messages printed by `su` or the
 * runtime) is ignored. Pure, so both ends can be tested without root.
 */
internal object RootProtocol {
    private const val PREFIX = "applock:"

    /** Printed by the root shell before it starts the helper: from here on, access was granted. */
    const val GRANTED_LINE = PREFIX + "granted"

    private val PACKAGE_NAME = Regex("[A-Za-z0-9_.]{1,255}")

    /** Nothing else is ever put on a line, so a name can't smuggle in another command. */
    fun isValidPackage(packageName: String): Boolean = PACKAGE_NAME.matches(packageName)

    /** What the helper can do to one app. Deliberately not a general shell. */
    enum class Action(val word: String) {
        FORCE_STOP("force-stop"),
        BLOCK_UNINSTALL("block-uninstall"),
        ALLOW_UNINSTALL("allow-uninstall"),
        IS_UNINSTALL_BLOCKED("is-uninstall-blocked"),
    }

    /** App to helper. */
    sealed interface Command {
        /** Answer with the tasks on screen. */
        data object ReadTasks : Command

        /** Report the tasks on screen whenever they change, or stop doing so. */
        data class Watch(val enabled: Boolean) : Command

        data class Act(val id: Int, val action: Action, val userId: Int, val packageName: String) : Command

        /** Have the system keep the app's process running for as long as the helper runs. */
        data class KeepAlive(val id: Int, val userId: Int, val packageName: String) : Command
    }

    /** Helper to app. */
    sealed interface Message {
        data object Granted : Message

        /** The helper is up and can read tasks. */
        data class Ready(val uid: Int) : Message

        /** Flattened names of the top activity of every visible task, the focused one first. */
        data class Tasks(val activities: List<String>) : Message

        /** Answer to [Command.Act] and [Command.KeepAlive]: the result, or null when it failed. */
        data class Result(val id: Int, val value: Boolean?) : Message
    }

    fun encode(command: Command): String = PREFIX + when (command) {
        Command.ReadTasks -> "tasks"
        is Command.Watch -> if (command.enabled) "watch on" else "watch off"
        is Command.Act -> {
            require(isValidPackage(command.packageName)) { "Not a package name" }
            "act ${command.id} ${command.action.word} ${command.userId} ${command.packageName}"
        }

        is Command.KeepAlive -> {
            require(isValidPackage(command.packageName)) { "Not a package name" }
            "keep-alive ${command.id} ${command.userId} ${command.packageName}"
        }
    }

    fun encode(message: Message): String = when (message) {
        Message.Granted -> GRANTED_LINE
        is Message.Ready -> "${PREFIX}ready ${message.uid}"
        is Message.Tasks -> (listOf("${PREFIX}tasks") + message.activities).joinToString(" ")
        is Message.Result -> "${PREFIX}result ${message.id} ${message.value ?: "failed"}"
    }

    fun parseCommand(line: String): Command? {
        val words = wordsOf(line) ?: return null
        return when (words[0]) {
            "tasks" -> Command.ReadTasks.takeIf { words.size == 1 }
            "watch" -> when (words.getOrNull(1)) {
                "on" -> Command.Watch(true)
                "off" -> Command.Watch(false)
                else -> null
            }

            "act" -> {
                if (words.size != 5) return null
                val id = words[1].toIntOrNull() ?: return null
                val action = Action.entries.firstOrNull { it.word == words[2] } ?: return null
                val userId = words[3].toIntOrNull()?.takeIf { it >= 0 } ?: return null
                val packageName = words[4].takeIf(::isValidPackage) ?: return null
                Command.Act(id, action, userId, packageName)
            }

            "keep-alive" -> {
                if (words.size != 4) return null
                val id = words[1].toIntOrNull() ?: return null
                val userId = words[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
                val packageName = words[3].takeIf(::isValidPackage) ?: return null
                Command.KeepAlive(id, userId, packageName)
            }

            else -> null
        }
    }

    fun parseMessage(line: String): Message? {
        val words = wordsOf(line) ?: return null
        return when (words[0]) {
            "granted" -> Message.Granted
            "ready" -> words.getOrNull(1)?.toIntOrNull()?.let(Message::Ready)
            "tasks" -> Message.Tasks(words.drop(1))
            "result" -> {
                val id = words.getOrNull(1)?.toIntOrNull() ?: return null
                Message.Result(id, words.getOrNull(2)?.toBooleanStrictOrNull())
            }

            else -> null
        }
    }

    private fun wordsOf(line: String): List<String>? {
        if (!line.startsWith(PREFIX)) return null
        return line.substring(PREFIX.length).trim().split(' ').takeIf { it[0].isNotEmpty() }
    }
}
