package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

/**
 * BH-PCP: Bidirectional Heterogeneous Partial Critical Path Algorithm.
 * 
 * 核心创新：
 * 1. 双向时间分析：结合BFWS思想，同时计算 EST (最早开始) 和 LFT (最晚结束)。
 * 2. 异构路径拆分：打破 IC-PCP 将整条关键路径绑定单一实例的限制。
 *    对于路径上的每个任务，尝试利用“松弛时间”将其降级到更便宜的实例，或者塞入现有实例的空闲时间窗（Gap Filling）。
 */
public class BHPCP implements Scheduler {

    private final double bestVMSpeed = VM.SPEEDS[VM.FASTEST];
    private Workflow wf;
    private Solution solution;

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        this.solution = new Solution();
        try {
            // Step 1: 全局双向时间分析 (计算初始的 EST, EFT, LFT)
            bidirectionalAnalysis(); 

            // Step 2: 递归分配关键路径
            // 从 Exit 任务开始回溯，优先满足关键路径
            assignParents(wf.get(wf.size() - 1)); 

            // Step 3: 收尾工作 (分配 Entry 和 Exit 虚拟任务)
            // 确保 Entry 任务在 Solution 中，否则 validate 会报错
            if (!solution.getRevMapping().containsKey(wf.get(0))) {
                VM earliest = getEarliestVM();
                if (earliest == null) earliest = new VM(VM.FASTEST); // 防止空解
                solution.addTaskToVM(earliest, wf.get(0), 0, false);
            }
            // 确保 Exit 任务在 Solution 中
            if (!solution.getRevMapping().containsKey(wf.get(wf.size()-1))) {
                VM latest = getLatestVM();
                if (latest == null) latest = new VM(VM.FASTEST);
                solution.addTaskToVM(latest, wf.get(wf.size() - 1), solution.calcMakespan(), true);
            }

            return solution;
        } catch (RuntimeException e) {
            e.printStackTrace();
            return null; 
        }
    }

    /**
     * 双向时间分析：
     * 正向计算 EST/EFT，反向计算 LFT。
     * LFT 是基于 Deadline 的硬约束。
     */
    private void bidirectionalAnalysis() {
        Task entryTask = wf.get(0);
        entryTask.setEST(0);
        entryTask.setEFT(0);
        entryTask.setAssigned(true); 

        // Forward Pass (计算最早开始时间)
        for (int i = 1; i < wf.size(); i++) {
            Task task = wf.get(i);
            double est = 0;
            double estForCritical = -1;
            Task criticalParent = null;

            for (Edge e : task.getInEdges()) {
                Task parent = e.getSource();
                // 强制使用 double 计算传输时间，避免精度丢失
                double readyTime = (double)e.getDataSize() / VM.NETWORK_SPEED;
                double parentFinish = parent.isAssigned() ? parent.getAFT() : parent.getEFT();
                readyTime += parentFinish;

                est = Math.max(est, readyTime);

                // 识别关键父任务：导致 EST 最大的那个未分配父任务
                if (readyTime > estForCritical && !parent.isAssigned()) {
                    estForCritical = readyTime;
                    criticalParent = parent;
                }
            }
            
            if (!task.isAssigned()) {
                task.setEST(est);
                task.setEFT(est + task.getTaskSize() / bestVMSpeed);
            }
            task.setCriticalParent(criticalParent);
        }

        // Backward Pass (计算最晚完成时间)
        Task exitTask = wf.get(wf.size() - 1);
        exitTask.setLFT(wf.getDeadline());
        
        for (int i = wf.size() - 2; i >= 0; i--) {
            Task task = wf.get(i);
            if (task.isAssigned()) continue;

            double lft = Double.MAX_VALUE;
            for (Edge e : task.getOutEdges()) {
                Task child = e.getDestination();
                double childStart;
                if (child.isAssigned()) {
                    childStart = child.getAST();
                } else {
                    childStart = child.getLFT() - (child.getTaskSize() / bestVMSpeed); 
                }
                double commTime = (double)e.getDataSize() / VM.NETWORK_SPEED;
                lft = Math.min(lft, childStart - commTime);
            }
            task.setLFT(lft);
        }
    }

    /**
     * 递归寻找并分配 PCP (Partial Critical Path)
     */
    private void assignParents(Task task) {
        if (task.isAssigned()) return;

        List<Task> pcp = new ArrayList<>();
        Task curr = task;
        
        // 构建当前任务的关键路径链
        while (curr != null && !curr.isAssigned()) {
            pcp.add(0, curr);
            curr = curr.getCriticalParent();
        }

        if (pcp.isEmpty()) return;

        // 关键修复：在调度当前 PCP 之前，必须先递归调度 PCP 中所有任务的所有父任务（依赖优先）
        for (Task t : pcp) {
            for (Edge e : t.getInEdges()) {
                Task p = e.getSource();
                if (!p.isAssigned()) {
                    assignParents(p); 
                }
            }
        }

        // 此时所有前驱已就绪，开始执行异构分配
        assignPathHeterogeneous(pcp);
        
        // 每次分配后更新全局时间，保证后续计算的准确性
        bidirectionalAnalysis(); 
    }

    /**
     * 核心策略：异构路径拆分
     * 尝试将 PCP 上的任务分配给不同的 VM，以利用价格差异和空闲时间。
     */
    private void assignPathHeterogeneous(List<Task> pcp) {
        Task first = pcp.get(0);
        Task last = pcp.get(pcp.size() - 1);
        
        double pathEST = first.getEST(); 
        double pathLFT = last.getLFT();

        // 1. 确定基准类型 (Base Type)：能满足整条路径 Deadline 的最便宜类型
        int baseType = -1;
        double totalSize = 0;
        for (Task t : pcp) totalSize += t.getTaskSize();

        for (int i = 0; i < VM.TYPE_NO; i++) {
            double duration = totalSize / VM.SPEEDS[i];
            // 加上 Evaluate.E 容错
            if (pathEST + duration <= pathLFT + Evaluate.E) {
                baseType = i;
                break; 
            }
        }
        if (baseType == -1) baseType = VM.FASTEST; // 如果都满足不了，选最快的

        // 2. 逐个任务分配 (贪心策略)
        for (int i = 0; i < pcp.size(); i++) {
            Task t = pcp.get(i);
            
            // 计算当前任务的严格 LFT：
            // 它是 (整个路径 LFT) - (后续任务在 Base Type 上的执行时间)
            double remainingWorkload = 0;
            for (int k = i + 1; k < pcp.size(); k++) remainingWorkload += pcp.get(k).getTaskSize();
            double timeForRemaining = remainingWorkload / VM.SPEEDS[baseType];
            double myStrictLFT = pathLFT - timeForRemaining;

            Allocation chosenAlloc = null;
            double minIncCost = Double.MAX_VALUE;

            // 选项 A: 检查所有已租用的 VM (Gap Filling - 填补碎片)
            for (VM vm : solution.keySet()) {
                double taskReady = calcReadyTime(t, vm);
                double vmFree = solution.getVMReadyTime(vm);
                double realStart = Math.max(vmFree, taskReady);
                double dur = t.getTaskSize() / vm.getSpeed();
                
                if (realStart + dur <= myStrictLFT + Evaluate.E) {
                    double incCost = calculateIncreasedCost(vm, realStart, realStart + dur);
                    if (incCost < minIncCost) {
                        minIncCost = incCost;
                        chosenAlloc = new Allocation(vm, t, realStart);
                    }
                }
            }

            // 选项 B: 尝试租用新 VM (从慢到快遍历)
            // 这一步实现了“异构拆分”，即关键路径上的小任务可能被分到慢速机器上
            for(int type=0; type < VM.TYPE_NO; type++) {
                 double speed = VM.SPEEDS[type];
                 double dur = t.getTaskSize() / speed;
                 double realStart = calcReadyTime(t, null); // null 表示假设新机器（必有传输时间）
                 
                 if (realStart + dur <= myStrictLFT + Evaluate.E) {
                     double cost = Math.ceil(dur / VM.INTERVAL) * VM.UNIT_COSTS[type];
                     if (cost < minIncCost) {
                         minIncCost = cost;
                         chosenAlloc = new Allocation(type, t, realStart);
                     }
                 }
            }

            // 兜底策略: 如果上述都没找到合法解，强制使用最快 VM
            if (chosenAlloc == null) {
                int type = VM.FASTEST;
                double realStart = calcReadyTime(t, null);
                chosenAlloc = new Allocation(type, t, realStart);
            }

            // 3. 提交分配结果
            if (chosenAlloc.getVM() == null) {
                // 如果是新 VM，需要反推类型并创建实例
                int type = VM.FASTEST;
                double dur = chosenAlloc.getFinishTime() - chosenAlloc.getStartTime();
                double speed = t.getTaskSize() / dur;
                // 找到对应的 VM 类型索引
                for(int k=0; k<VM.SPEEDS.length; k++){
                    if(Math.abs(VM.SPEEDS[k] - speed) < 0.001) {
                        type = k; break;
                    }
                }
                VM newVM = new VM(type);
                solution.addTaskToVM(newVM, t, chosenAlloc.getStartTime(), true);
            } else {
                solution.addTaskToVM(chosenAlloc.getVM(), t, chosenAlloc.getStartTime(), true);
            }
            
            // 标记任务为已分配
            t.setAssigned(true);
            t.setAST(chosenAlloc.getStartTime());
            t.setAFT(chosenAlloc.getFinishTime());
        }
    }

    /**
     * 计算任务 t 在目标 VM 上的最早就绪时间 (Ready Time)
     * 必须包含父任务完成时间和数据传输时间
     */
    private double calcReadyTime(Task t, VM targetVM) {
        double maxReady = 0;
        for (Edge e : t.getInEdges()) {
            Task parent = e.getSource();
            
            // 关键修复：Entry 任务处理
            // Entry 任务总是在 0 时刻完成。
            // 即使是 Entry，我们也要假设有传输时间（除非 Validate 逻辑特别豁免），
            // 这样计算出的 StartTime 偏大，是安全的（Over-estimate）。
            if (parent == wf.get(0) || parent.getName().equalsIgnoreCase("entry")) {
                double transfer = (double)e.getDataSize() / VM.NETWORK_SPEED;
                maxReady = Math.max(maxReady, transfer);
                continue;
            }
            
            Allocation pAlloc = solution.getRevMapping().get(parent);
            if (pAlloc == null) {
                // 如果父任务没调度，这是严重逻辑错误
                throw new RuntimeException("Dependency violation: Parent " + parent.getName() + " not scheduled.");
            } else {
                double avail = pAlloc.getFinishTime();
                
                // 只有当目标 VM 和父任务 VM 是同一个实例对象时，才免除传输时间
                boolean isSameVM = (targetVM != null && pAlloc.getVM() == targetVM);
                
                if (!isSameVM) {
                    avail += (double)e.getDataSize() / VM.NETWORK_SPEED;
                }
                
                maxReady = Math.max(maxReady, avail);
            }
        }
        return maxReady;
    }

    /**
     * 计算在现有 VM 上插入任务增加的成本
     * 考虑了云环境的计费区间 (INTERVAL)
     */
    private double calculateIncreasedCost(VM vm, double start, double finish) {
        double oldStart = solution.getVMLeaseStartTime(vm);
        double oldEnd = solution.getVMLeaseEndTime(vm);
        double oldCost = solution.calcVMCost(vm);

        double newStart = Math.min(oldStart, start);
        double newEnd = Math.max(oldEnd, finish); 
        
        double newCost = Math.ceil((newEnd - newStart) / VM.INTERVAL) * vm.getUnitCost();
        return newCost - oldCost;
    }

    private VM getEarliestVM() {
        VM vm = null;
        double minT = Double.MAX_VALUE;
        for (VM v : solution.keySet()) {
            if (solution.getVMLeaseStartTime(v) < minT) {
                minT = solution.getVMLeaseStartTime(v);
                vm = v;
            }
        }
        return vm;
    }

    private VM getLatestVM() {
        VM vm = null;
        double maxT = -1;
        for (VM v : solution.keySet()) {
            if (solution.getVMLeaseEndTime(v) > maxT) {
                maxT = solution.getVMLeaseEndTime(v);
                vm = v;
            }
        }
        return vm;
    }
}