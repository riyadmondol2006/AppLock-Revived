package dev.riyadm.applock.root

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.root.RootProtocol.Action
import dev.riyadm.applock.root.RootProtocol.Command
import dev.riyadm.applock.root.RootProtocol.Message
import org.junit.Assert.assertThrows
import org.junit.Test

class RootProtocolTest {

    @Test
    fun commandsSurviveTheTrip() {
        val commands = listOf(Command.ReadTasks, Command.Watch(true), Command.Watch(false), Command.KeepAlive(8, 10, "com.example")) +
                Action.entries.map { Command.Act(7, it, 10, "com.example.app_1") }
        for (command in commands) {
            assertThat(RootProtocol.parseCommand(RootProtocol.encode(command))).isEqualTo(command)
        }
    }

    @Test
    fun messagesSurviveTheTrip() {
        val messages = listOf(
            Message.Granted,
            Message.Ready(0),
            Message.Tasks(emptyList()),
            Message.Tasks(listOf("com.example/com.example.Main\$Inner", "com.other/.Home")),
            Message.Result(3, true),
            Message.Result(4, false),
            Message.Result(5, null),
        )
        for (message in messages) {
            assertThat(RootProtocol.parseMessage(RootProtocol.encode(message))).isEqualTo(message)
        }
    }

    @Test
    fun packageNamesCantCarryAnotherCommand() {
        for (name in listOf("", "a b", "com.a\napplock:act 1 force-stop 0 com.b", "com.a;reboot", "com.ä")) {
            assertThat(RootProtocol.isValidPackage(name)).isFalse()
            assertThrows(IllegalArgumentException::class.java) {
                RootProtocol.encode(Command.Act(1, Action.FORCE_STOP, 0, name))
            }
        }
    }

    @Test
    fun everythingElseIsIgnored() {
        val noise = listOf(
            "", "applock:", "applock: ", "tasks", "WARNING: linker: something", "applock:unknown",
            "applock:watch", "applock:act 1 force-stop 0", "applock:act x force-stop 0 com.a",
            "applock:act 1 reboot 0 com.a", "applock:act 1 force-stop -1 com.a",
            "applock:act 1 force-stop 0 com.a com.b", "applock:keep-alive 1", "applock:keep-alive 1 com.a", "applock:keep-alive 1 -1 com.a", "applock:keep-alive 1 0 com.a;b", "applock:act 1 force-stop 0 com.a;reboot",
        )
        for (line in noise) assertThat(RootProtocol.parseCommand(line)).isNull()

        for (line in listOf("", "granted", "Permission denied", "applock:", "applock:ready", "applock:ready x", "applock:result")) {
            assertThat(RootProtocol.parseMessage(line)).isNull()
        }
    }
}
