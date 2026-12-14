package net.reactivecore.nativeio.http.message

import java.io.IOException

import net.reactivecore.nativeio.Fork
import net.reactivecore.nativeio.TestConnections.writeAll
import net.reactivecore.nativeio.http.MemoryConnection

class MessageOutputSpec extends munit.FunSuite {
  test("holds bytes back until flush") {
    val connection = new MemoryConnection()
    val output     = new MessageOutput(connection)
    output.writeText("aé")
    assertEquals(connection.written, "")
    output.flush()
    output.flush()
    assertEquals(connection.written, "aé")
  }

  test("keeps the order of small and large writes") {
    val connection = new MemoryConnection()
    val output     = new MessageOutput(connection)
    val parts      = Seq("small", "x" * 8191, "y" * 8192, "z" * 20000, "end")
    parts.foreach(part => writeAll(output, part.getBytes))
    output.flush()
    assertEquals(connection.written, parts.mkString)
  }

  test("refuses everything after an interrupted write") {
    val connection = new MemoryConnection()
    val output     = new MessageOutput(connection)
    output.writeText("a")
    connection.interruptNextWrite()
    assert(new Fork(output.flush()).join().left.exists(_.isInstanceOf[InterruptedException]))
    intercept[IOException](output.flush())
    intercept[IOException](output.writeText("b"))
    assertEquals(connection.written, "")
  }
}
