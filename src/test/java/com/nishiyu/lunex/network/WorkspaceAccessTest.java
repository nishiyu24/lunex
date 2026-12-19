package com.nishiyu.lunex.network;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** ワークスペースを読み書きしてよいかの規則（PL-6c）。ゲームの中の経路は {@code WorkspaceAccessGameTests}。 */
class WorkspaceAccessTest {

    @Test
    void operatorsAndSingleplayerOwnersMayEditAnyWorkspace() {
        assertTrue(WorkspaceAccess.decide(true, false, Set.of(), "default"));
        assertTrue(WorkspaceAccess.decide(false, true, Set.of(), "anything"));
    }

    @Test
    void othersOnlyWhatTheyOpenedInTheGame() {
        assertTrue(WorkspaceAccess.decide(false, false, Set.of("biomob_1"), "biomob_1"));
        assertFalse(WorkspaceAccess.decide(false, false, Set.of("biomob_1"), "biomob_2"));
        assertFalse(WorkspaceAccess.decide(false, false, Set.of(), "default"), "結び付けていないページの既定のワークスペースも同じ");
        assertFalse(WorkspaceAccess.decide(false, false, Set.of(""), ""), "空の名前は開いたことにならない");
        assertFalse(WorkspaceAccess.decide(false, false, Set.of(), null));
    }
}
