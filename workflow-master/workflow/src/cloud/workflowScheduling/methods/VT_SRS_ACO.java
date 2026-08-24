package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

/**
 * VT-SRS-ACO: VM-Transition based Ant Colony Optimization with Rigid Slack Removal
 * * 核心创新：
 * 1. 视角转换：将调度问题建模为数据流在 VM 拓扑上的路径搜索问题。
 * 2. 降维打击：信息素矩阵维度仅与 VM 类型数相关 (O(M^2))，与任务数无关。
 * 3. 原生数据局部性：通过 VM-VM 转移概率，自动优化数据传输。
 */
public class VT_SRS_ACO implements Scheduler {

    // --- ACO 参数 ---
    private static final int NO_OF_ANTS = 20;
    private static final int MAX_ITERATIONS = 50;
    private static final double ALPHA = 1.0; // 信息素权重
    private static final double BETA = 2.0;  // 启发式权重 (传输代价)
    private static final double RHO = 0.1;   // 挥发率
    private static final double Q = 100.0;   // 信息素强度

    private Workflow wf;
    private Map<Integer, Double> srsSubDeadlines;
    
    // 【核心数据结构】：VM 到 VM 的转移信息素
    // 维度：[Source_VM_Type][Target_VM_Type]
    // 特别地：type=VM.TYPE_NO 表示 "Entry/虚拟源"
    private double[][] transitionPheromone; 

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        this.srsSubDeadlines = new HashMap<>();

        // 1. 预处理
        initSRSParams();
        initTransitionPheromones();

        Solution globalBest = null;

        // 2. 迭代主循环
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            List<Ant> ants = new ArrayList<>();
            Solution iterBest = null;

            for (int k = 0; k < NO_OF_ANTS; k++) {
                Ant ant = new Ant();
                Solution sol = ant.constructSolution();
                
                // 有效性检查
                if (sol.validate(wf) && sol.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
                    if (iterBest == null || sol.calcCost() < iterBest.calcCost()) {
                        iterBest = sol;
                    }
                    if (globalBest == null || sol.calcCost() < globalBest.calcCost()) {
                        globalBest = sol;
                    }
                }
                ants.add(ant);
            }

            // 3. 信息素更新 (基于边的更新)
            updateTransitionPheromones(iterBest);
            
            // 打印日志
            if (iter % 10 == 0 && globalBest != null) {
                System.out.printf("Iter: %d | Cost: %.2f | Time: %.2f\n", 
                        iter, globalBest.calcCost(), globalBest.calcMakespan());
            }
        }

        return globalBest != null ? globalBest : new ProLiS_SRS(2.0).schedule(wf); // 兜底
    }

    // --- SRS 参数计算 (保持不变，确保刚性约束) ---
    private void initSRSParams() {
        wf.calcPURank(2.0);
        double cpLength = wf.get(0).getpURank();
        double ratio = wf.getDeadline() / cpLength;

        for (Task task : wf) {
            double naturalFinish = cpLength - task.getpURank() + task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            double subDeadline = naturalFinish * ratio;

            double maxNetwork = 0;
            for (Edge e : task.getOutEdges()) {
                maxNetwork = Math.max(maxNetwork, e.getDataSize() / VM.NETWORK_SPEED);
            }

            if (ratio > 1.0) {
                double fakeSlack = maxNetwork * (ratio - 1.0);
                subDeadline -= fakeSlack; 
            }
            srsSubDeadlines.put(task.getId(), Math.min(subDeadline, wf.getDeadline()));
        }
    }

    // --- 【新】初始化转移信息素 ---
    private void initTransitionPheromones() {
        // 大小为 (VM类型数 + 1) * (VM类型数)
        // 最后一个索引 VM.TYPE_NO 代表 "无前驱/Entry" 的虚拟源
        int dim = VM.TYPE_NO + 1;
        transitionPheromone = new double[dim][VM.TYPE_NO];
        
        for (int i = 0; i < dim; i++) {
            Arrays.fill(transitionPheromone[i], 1.0); 
            
            // 初始偏置：对角线（同类型/同VM）给予略高的初始值，鼓励 Data Locality
            if (i < VM.TYPE_NO) {
                transitionPheromone[i][i] = 2.0; 
            }
        }
    }

    // --- 【新】更新转移信息素 ---
    private void updateTransitionPheromones(Solution bestSol) {
        // 1. 全局挥发
        for (int i = 0; i < transitionPheromone.length; i++) {
            for (int j = 0; j < transitionPheromone[i].length; j++) {
                transitionPheromone[i][j] *= (1.0 - RHO);
            }
        }

        // 2. 最优解增强
        if (bestSol == null) return;
        
        double reward = Q / bestSol.calcCost();
        Map<Task, Allocation> mapping = bestSol.getRevMapping();

        // 遍历最优解中的每一条“数据流边”
        for (Task task : wf) {
            if ("entry".equals(task.getName()) || "exit".equals(task.getName())) continue;
            
            Allocation currentAlloc = mapping.get(task);
            if(currentAlloc == null) continue;
            int targetType = currentAlloc.getVM().getType();

            // 找到主要数据来源 (Dominant Parent)
            int sourceType = getDominantParentType(task, mapping);
            
            // 增强这条边 (Source_Type -> Target_Type)
            transitionPheromone[sourceType][targetType] += reward;
        }
    }

    // 获取主导父节点的 VM 类型 (用于确定跳转源)
    private int getDominantParentType(Task task, Map<Task, Allocation> mapping) {
        int dominantType = VM.TYPE_NO; // 默认为虚拟源
        long maxData = -1;

        for (Edge in : task.getInEdges()) {
            Task parent = in.getSource();
            Allocation pAlloc = mapping.get(parent);
            
            // 如果父任务是 entry，或者父任务未调度，视为虚拟源
            if (pAlloc == null || "entry".equals(parent.getName())) continue;

            if (in.getDataSize() > maxData) {
                maxData = in.getDataSize();
                dominantType = pAlloc.getVM().getType();
            }
        }
        return dominantType;
    }

    // --- 内部类 Ant (重构核心) ---
    private class Ant {
        Solution solution = new Solution();

        public Solution constructSolution() {
            // 拓扑排序任务列表
            List<Task> sortedTasks = new ArrayList<>(wf);
            Collections.sort(sortedTasks, new Task.PURankComparator());
            Collections.reverse(sortedTasks);

            for (Task task : sortedTasks) {
                if ("entry".equals(task.getName())) {
                    solution.addTaskToVM(new VM(VM.SLOWEST), task, 0, true);
                    continue;
                }
                if ("exit".equals(task.getName())) {
                    finalizeExit(task);
                    continue;
                }
                
                // 【核心变更】：基于 VM 转移选择目标
                selectVMByTransition(task);
            }
            return solution;
        }

        private void selectVMByTransition(Task task) {
            // 1. 确定源头状态 (Source State)
            // 蚂蚁站在当前任务上，回头看：数据主要是从哪类 VM 传过来的？
            int sourceType = getDominantParentType(task, solution.getRevMapping());
            
            // 2. 准备候选集合 (Target Candidates)
            List<Candidate> candidates = getTransitionCandidates(task);
            
            double sumProb = 0.0;
            double limit = srsSubDeadlines.get(task.getId());

            // 3. 计算转移概率
            for (Candidate c : candidates) {
                // SRS 刚性约束检查 (Pre-check)
                if (c.finishTime > limit + Evaluate.E) {
                    c.prob = 0.0; // 超时直接剔除，不予考虑
                    continue;
                }

                // 转移信息素 (Source -> Target)
                double tau = transitionPheromone[sourceType][c.vm.getType()];
                
                // 启发式信息 (Heuristic)
                // 包含：计算成本 + 传输成本 + 传输时间
                // 如果是同 VM (c.isLocal)，传输成本/时间为0，启发式值会极高
                double transferCost = c.transferCost;
                double execCost = c.addedCost;
                double totalCost = transferCost + execCost;
                
                double eta = 1.0 / (totalCost + 0.01); 
                
                // 数据局部性额外奖励 (Data Locality Bonus)
                double localityBonus = c.isLocal ? 5.0 : 1.0; 

                c.prob = Math.pow(tau, ALPHA) 
                       * Math.pow(eta, BETA) 
                       * localityBonus;
                
                sumProb += c.prob;
            }

            // 4. 轮盘赌选择
            Candidate selected = null;
            if (sumProb <= 1e-9) {
                // 如果所有路径都超时，不得不选一个 (降级为选最早完成的)
                selected = candidates.stream().min(Comparator.comparingDouble(x -> x.finishTime)).orElse(candidates.get(0));
            } else {
                double r = Math.random() * sumProb;
                double p = 0;
                for (Candidate c : candidates) {
                    p += c.prob;
                    if (r <= p) { selected = c; break; }
                }
                if (selected == null) selected = candidates.get(candidates.size()-1);
            }
            
            solution.addTaskToVM(selected.vm, task, selected.est, true);
        }

        private List<Candidate> getTransitionCandidates(Task task) {
            List<Candidate> list = new ArrayList<>();
            Set<VM> checked = new HashSet<>();

            // 策略：只看父节点所在的 VM (Data Locality) + 每种类型的新 VM
            
            // A. 父节点所在的 VM (极大概率是最佳选择)
            for (Edge in : task.getInEdges()) {
                Allocation pAlloc = solution.getRevMapping().get(in.getSource());
                if (pAlloc != null && pAlloc.getVM() != null) {
                    VM pVM = pAlloc.getVM();
                    if (!checked.contains(pVM)) {
                        evaluateAndAdd(list, task, pVM, false);
                        checked.add(pVM);
                    }
                }
            }
            
            // B. 现有 VM (补充几个，防止过早收敛)
            int count = 0;
            for(VM vm : solution.keySet()) {
                if(!checked.contains(vm) && count < 5) { // 限制数量以加速
                    evaluateAndAdd(list, task, vm, false);
                    checked.add(vm);
                    count++;
                }
            }

            // C. 新 VM (每种类型一个，代表"跳转"到新资源)
            for (int type = 0; type < VM.TYPE_NO; type++) {
                evaluateAndAdd(list, task, new VM(type), true);
            }
            
            return list;
        }

        private void evaluateAndAdd(List<Candidate> list, Task task, VM vm, boolean isNew) {
            double est = solution.calcEST(task, vm);
            double exec = task.getTaskSize() / vm.getSpeed();
            double finish = est + exec;
            
            // 计算计算成本
            double addedCost = 0;
            if (isNew) {
                addedCost = vm.getUnitCost();
            } else {
                double oldEnd = solution.getVMLeaseEndTime(vm);
                double oldCost = solution.calcVMCost(vm);
                double newEnd = Math.max(oldEnd, finish);
                double start = solution.getVMLeaseStartTime(vm); 
                double newCost = Math.ceil((newEnd - start) / VM.INTERVAL) * vm.getUnitCost();
                addedCost = Math.max(0, newCost - oldCost);
            }

            // 计算传输成本 (Transfer Cost) - 这是 VT-ACO 的关键
            double transferCost = 0;
            boolean isLocal = false;
            for(Edge in : task.getInEdges()) {
                Allocation pAlloc = solution.getRevMapping().get(in.getSource());
                if(pAlloc != null) {
                    if (pAlloc.getVM() != vm) {
                        // 跨机传输：产生传输时间(已含在EST里)和潜在的传输费用(如果是跨区)
                        // 这里简化模型：假设传输只影响时间，或按流量计费
                        // 为了引导算法，我们给跨机加一个虚拟惩罚成本
                        transferCost += (in.getDataSize() / 1e6) * 0.01; 
                    } else {
                        isLocal = true; // 至少有一个父节点在本地
                    }
                }
            }

            list.add(new Candidate(vm, est, finish, addedCost, transferCost, isLocal));
        }

        private void finalizeExit(Task task) {
             double maxFinish = 0;
             for(Edge in : task.getInEdges()) {
                 Allocation a = solution.getRevMapping().get(in.getSource());
                 if(a != null) maxFinish = Math.max(maxFinish, a.getFinishTime());
             }
             solution.addTaskToVM(new VM(VM.FASTEST), task, maxFinish, true);
        }
    }

    private class Candidate {
        VM vm;
        double est;
        double finishTime;
        double addedCost;
        double transferCost;
        boolean isLocal;
        double prob;

        public Candidate(VM vm, double est, double finish, double aCost, double tCost, boolean local) {
            this.vm = vm;
            this.est = est;
            this.finishTime = finish;
            this.addedCost = aCost;
            this.transferCost = tCost;
            this.isLocal = local;
        }
    }
}