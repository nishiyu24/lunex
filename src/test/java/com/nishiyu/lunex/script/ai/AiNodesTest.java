package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.bio.entity.bt.BtNode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code bt.run} の中で行動の葉に渡す文脈（{@link AiNodes.Recorder}。PE-6）。 */
class AiNodesTest {

    /** {@link BtNode.Context} のメソッドを 1 つでも渡し忘れると、既定の実装（何もしない）に落ちて木の評価が狂う。 */
    @Test
    void recorderForwardsEveryContextMethod() {
        List<String> missing = new ArrayList<>();
        for (Method m : BtNode.Context.class.getMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            try {
                Method impl = AiNodes.Recorder.class.getDeclaredMethod(m.getName(), m.getParameterTypes());
                if (impl.getDeclaringClass() != AiNodes.Recorder.class) missing.add(m.getName());
            } catch (NoSuchMethodException e) {
                missing.add(m.getName());
            }
        }
        assertEquals(List.of(), missing, "AiNodes.Recorder で渡していないメソッド");
    }
}
