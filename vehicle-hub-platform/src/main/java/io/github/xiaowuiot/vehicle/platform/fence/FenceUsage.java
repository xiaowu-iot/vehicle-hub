package io.github.xiaowuiot.vehicle.platform.fence;

import java.util.List;

/**
 * 谁在引用围栏（由报警规则实现）。围栏包不反过来依赖规则包，删除围栏前通过它检查。
 */
public interface FenceUsage {

    /** 引用了这个围栏的规则名称，没有返回空列表。 */
    List<String> referencedBy(long fenceId);
}
