package com.nishiyu.lunex.script.lang;

import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.TestAbortedException;

import static org.junit.jupiter.api.Assertions.assertThrows;

/** 道具がないとき、手元では飛ばし、CI では失敗する（S-5）。 */
class ExternalToolTest {

    @Test
    void aMissingToolSkipsLocallyAndFailsInCi() {
        assertThrows(TestAbortedException.class, () -> ExternalTool.missing("x", false));
        assertThrows(AssertionFailedError.class, () -> ExternalTool.missing("x", true));
    }
}
