package net.reactivecore.nativeio.http.message

import sttp.model.Method

class SyntaxSpec extends munit.FunSuite {
  test("tokens") {
    Seq("GET", "x-A_1", "!#$%&'*+-.^_`|~").foreach(text => assert(Syntax.isToken(text), text))
    Seq("", "a b", "a:", "a\t", "(a)", "\u00e9", "a\u0000").foreach(text => assert(!Syntax.isToken(text), text))
  }

  test("header values") {
    Seq("", "a b\tc", "\u00e9\u00ff\u0080").foreach(text => assert(Syntax.isFieldValue(text), text))
    Seq("\r", "\n", "\u0000", "\u007f", "\u20ac").foreach(text => assert(!Syntax.isFieldValue(text), text))
  }

  test("request targets") {
    Seq("/", "/a?b=http://x", "*", "http://x/a", "a+b-1.c://x").foreach { target =>
      assert(Syntax.isTarget(Method.GET, target), target)
    }
    Seq("", "a", "a?b=http://x", "://x", "1a://x", "/a b", "/\u00e9", "/a\u007f", "x:443").foreach { target =>
      assert(!Syntax.isTarget(Method.GET, target), target)
    }
    assert(Syntax.isTarget(Method.CONNECT, "x:443"))
    assert(!Syntax.isTarget(Method.CONNECT, ""))
  }

  test("numbers") {
    assert(Syntax.isDigits("0123456789"))
    Seq("", "-1", "1 ", "a", "\u0661").foreach(text => assert(!Syntax.isDigits(text), text))
    assertEquals(" 09afAFgG\u0661".filter(Syntax.isHexDigit), "09afAF")
  }

  test("trim removes spaces and tabs only") {
    assertEquals(Syntax.trim(" \ta b\t "), "a b")
    assertEquals(Syntax.trim(" \t"), "")
    assertEquals(Syntax.trim("\u0000a\u0000"), "\u0000a\u0000")
  }

  test("list elements of several headers, also empty ones") {
    assertEquals(Syntax.listElements(Seq("A, b\t", "c,")), Seq("a", "b", "c", ""))
    assertEquals(Syntax.listElements(Nil), Nil)
  }
}
