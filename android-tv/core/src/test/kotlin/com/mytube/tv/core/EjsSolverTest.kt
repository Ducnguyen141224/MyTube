package com.mytube.tv.core

import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.player.EjsSolver
import com.mytube.tv.core.player.PlayerScript
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EjsSolverTest {
    @Test
    fun parsesPlayerIdAndSignatureTimestamp() {
        val api = """var scriptUrl = 'https:\/\/www.youtube.com\/s\/player\/b485e332\/www-widgetapi.vflset\/www-widgetapi.js';"""
        assertEquals("b485e332", EjsSolver.parsePlayerId(api))
        assertEquals("0123abcd", EjsSolver.parsePlayerId("https://www.youtube.com/s/player/0123abcd/base.js"))
        assertNull(EjsSolver.parsePlayerId("nothing here"))
        assertEquals(20779L, EjsSolver.parseSignatureTimestamp("a={signatureTimestamp:20779,b:1}"))
        assertEquals(20780L, EjsSolver.parseSignatureTimestamp("signatureTimestamp=20780&x"))
        assertNull(EjsSolver.parseSignatureTimestamp("no sts"))
    }

    @Test
    fun bundlesValidSolverScriptsInResources() {
        val solver = EjsSolver(HttpClient())
        val (lib, core) = solver.loadScripts()
        assertTrue("Expected non-empty lib script", lib.length > 50_000)
        assertTrue("Expected non-empty core script", core.length > 1_000)
    }

    @Test
    fun cachesSolvedChallengesByPlayerIdAndType() = runTest {
        var calls = 0
        val solver = EjsSolver(
            http = HttpClient(),
            executor = { _ ->
                calls++
                """{"type":"result","responses":[{"type":"result","data":{"abc":"SOLVED_N"}},{"type":"result","data":{"xyz":"SOLVED_SIG"}}]}"""
            },
        )
        val p1 = PlayerScript("1111aaaa", "var js = 1;", 20001L)
        val first = solver.solve(p1, listOf("abc"), listOf("xyz"))
        assertEquals("SOLVED_N", first.n["abc"])
        assertEquals("SOLVED_SIG", first.sig["xyz"])
        assertEquals(1, calls)

        // Second call hits LRU cache — zero JS executions.
        val cached = solver.solve(p1, listOf("abc"), listOf("xyz"))
        assertEquals("SOLVED_N", cached.n["abc"])
        assertEquals("SOLVED_SIG", cached.sig["xyz"])
        assertEquals(1, calls)

        // Different player version invalidates key space.
        val p2 = PlayerScript("2222bbbb", "var js = 2;", 20002L)
        solver.solve(p2, listOf("abc"), listOf("xyz"))
        assertEquals(2, calls)
    }

    @Test
    fun solverProgramIncludesStructuredCloneAndBothExportShims() {
        val program = EjsSolver.buildSolverProgram("var lib = {};", "var jsc = () => ({});", """{"type":"player"}""")
        assertTrue(program.contains("structuredClone"))
        assertTrue(program.contains("typeof jsc === 'function' ? jsc : jsc.default"))
        assertTrue(program.contains("require ="))
    }
}
