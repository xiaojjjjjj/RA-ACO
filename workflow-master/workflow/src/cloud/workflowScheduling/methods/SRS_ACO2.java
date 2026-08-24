package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

/**
 * SRS-ACO Adaptive (Final Optimized Version)
 * * 核心机制：Network-Rigidity-Aware Scheduling
 * 1. 自适应 Lambda 控制：基于 CCR 识别工作流类型。
 * 2. SRS 刚性时间扣除：防止刚性传输时间被误认为是松弛时间。
 * 3. 刚性感知搜索策略：
 * - 对于数据密集型 (High Lambda): 强制数据局部性 (High Locality) + 严格剪枝 (Strict Pruning)。
 * - 对于计算密集型 (Low Lambda): 弱局部性 + 柔性剪枝。
 */
public class SRS_ACO2 implements Scheduler {

    // --- ACO 参数 ---
    private static final int NO_OF_ANTS = 15;
    private static final int MAX_ITERATIONS = 50;
    
    // 启发式权重 (默认为计算密集型优化)
    private static final double ALPHA = 1.0;      // 信息素权重
    private static final double BETA_COST = 2.0;  // 默认成本权重 (偏高，倾向于省钱)
    private static final double BETA_TIME = 1.0;  // 默认时间权重
    
    private static final double RHO = 0.1;        // 全局蒸发率
    private static final double RHO_PENALTY = 0.2;// 惩罚蒸发率
    private static final double Q = 500.0;

    private Workflow wf;
    private Map<Integer, Double> srsSubDeadlines;
    private double[][] pheromone;
    private double lambda; // 自适应因子 (0.0: 计算型 -> 1.0: 数据型)

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        this.srsSubDeadlines = new HashMap<>();
        
        // 1. 初始化 SRS 参数 (计算 Lambda 和 子截止期)
        initSRSParams();    
        initPheromones();

        Solution globalBest = null;

        // 2. 种子注入 (ProLiS) - 加速收敛
        Solution seed = new ProLiS_SRS(2.0).schedule(wf);
        if (seed.validate(wf) && seed.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
            globalBest = seed;
            updatePheromones(Collections.emptyList(), seed);
        }

        // 3. ACO 主循环
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            List<Ant> ants = new ArrayList<>();
            Solution iterBest = null;

            for (int k = 0; k < NO_OF_ANTS; k++) {
                Ant ant = new Ant();
                Solution sol = ant.constructSolution();
                ants.add(ant);

                if (sol.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
                    if (iterBest == null || sol.calcCost() < iterBest.calcCost()) {
                        iterBest = sol;
                    }
                    if (globalBest == null || sol.calcCost() < globalBest.calcCost()) {
                        globalBest = sol;
                    }
                }
            }
            // 更新信息素 (奖励最优 + 惩罚违约)
            updatePheromones(ants, iterBest != null ? iterBest : globalBest);
            
            // 如果本轮没找到可行解，进行全局蒸发避免停滞
            if (iterBest == null) evaporateGlobal(0.2); 
        }

        if (globalBest == null) {
            System.out.println("ACO failed to find valid solution. Returning seed.");
            return seed; 
        }
        return globalBest;
    }

    // --- 核心逻辑 1: 自适应参数初始化 ---
    private void initSRSParams() {
        wf.calcPURank(2.0);
        double cpLength = wf.get(0).getpURank();
        double ratio = wf.getDeadline() / cpLength;

        // 计算 CCR (Communication to Computation Ratio)
        double ccr = calculateCCR(wf);

        // 映射 Lambda: CCR越高，Lambda越大，代表网络越刚性
        if (ccr >= 0.5) {
            lambda = 1.0; // Montage, CyberShake
        } else if (ccr <= 0.1) {
            lambda = 0.0; // LIGO, Epigenomics
        } else {
            lambda = (ccr - 0.1) / 0.4; 
        }

        // 计算 SRS 子截止期
        for (Task task : wf) {
            double naturalFinish = cpLength - task.getpURank() + task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            double subDeadline = naturalFinish * ratio;

            double maxNetwork = 0;
            for (Edge e : task.getOutEdges()) {
                maxNetwork = Math.max(maxNetwork, e.getDataSize() / VM.NETWORK_SPEED);
            }

            // 刚性时间扣除：如果 ratio > 1，扣除被虚假放大的传输时间
            if (ratio > 1.0) {
                double fakeSlack = maxNetwork * (ratio - 1.0);
                subDeadline -= fakeSlack * lambda; 
            }
            
            srsSubDeadlines.put(task.getId(), Math.min(subDeadline, wf.getDeadline()));
        }
    }

    private double calculateCCR(Workflow wf) {
        double totalTransfer = 0;
        double totalExec = 0;
        double avgSpeed = 0;
        for(double s : VM.SPEEDS) avgSpeed += s;
        avgSpeed /= VM.SPEEDS.length;

        for (Task t : wf) {
            if (t.getName().equals("entry") || t.getName().equals("exit")) continue;
            totalExec += t.getTaskSize() / avgSpeed;
            for (Edge e : t.getOutEdges()) totalTransfer += e.getDataSize() / VM.NETWORK_SPEED;
        }
        if (totalExec == 0) return 1.0;
        return totalTransfer / totalExec;
    }

    private void initPheromones() {
        pheromone = new double[wf.size()][VM.TYPE_NO];
        for (int i = 0; i < wf.size(); i++) Arrays.fill(pheromone[i], 1.0);
    }

    private void updatePheromones(List<Ant> ants, Solution best) {
        evaporateGlobal(RHO);
        if (best != null) {
            double reward = Q / best.calcCost();
            for (Map.Entry<Task, Allocation> e : best.getRevMapping().entrySet()) {
                if (e.getValue().getVM() != null)
                    pheromone[e.getKey().getId()][e.getValue().getVM().getType()] += reward;
            }
        }
        // 细粒度惩罚：只惩罚那些导致超时的具体分配
        for (Ant ant : ants) {
            if (ant.solution.calcMakespan() > wf.getDeadline()) {
                for (Map.Entry<Task, Allocation> e : ant.solution.getRevMapping().entrySet()) {
                    Task t = e.getKey();
                    if (e.getValue().getFinishTime() > srsSubDeadlines.get(t.getId())) {
                        pheromone[t.getId()][e.getValue().getVM().getType()] *= (1.0 - RHO_PENALTY);
                    }
                }
            }
        }
    }

    private void evaporateGlobal(double rate) {
        for(int i=0; i<wf.size(); i++)
            for(int j=0; j<VM.TYPE_NO; j++)
                pheromone[i][j] *= (1.0 - rate);
    }

    // --- 蚂蚁类 ---
    private class Ant {
        Solution solution = new Solution();

        public Solution constructSolution() {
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
                selectVM(task);
            }
            return solution;
        }

        private void finalizeExit(Task task) {
             double maxFinish = 0;
             for(Edge in : task.getInEdges()) {
                 Allocation a = solution.getRevMapping().get(in.getSource());
                 if(a != null) maxFinish = Math.max(maxFinish, a.getFinishTime());
             }
             solution.addTaskToVM(new VM(VM.FASTEST), task, maxFinish, true);
        }

        // --- 核心逻辑 2: 刚性感知搜索策略 ---
        private void selectVM(Task task) {
            List<Candidate> candidates = getCandidates(task);
            double limit = srsSubDeadlines.get(task.getId());
            double sumProb = 0.0;

            for (Candidate c : candidates) {
                double finish = c.finishTime;
                
                // 1. 成本启发式 (Gap Filling 奖励)
                // 如果 addedCost 极小，说明利用了空隙，给予 1000 倍奖励
                double etaCost = (c.addedCost <= 0.001) ? 1000.0 : (1.0 / (c.addedCost + 0.01));
                
                // 2. 时间启发式
                double etaTime = 1.0 / (finish + 0.0001);

                // [关键修复] 3. 局部性策略 (Locality Strategy)
                double localityBonus = 1.0;
                double currentBetaCost = BETA_COST;

                if (lambda >= 0.9) {
                    // === Montage/CyberShake 模式 ===
                    if (c.isParentVM) {
                        localityBonus = 50.0; // 极强奖励：必须复用 VM 以消除传输
                    }
                    // 降低对单任务成本的敏感度，防止为了省小钱而开新 VM (导致传输时间增加)
                    currentBetaCost = 1.0; 
                } else {
                    // === LIGO/Epigenomics 模式 ===
                    if (c.isParentVM) {
                        localityBonus = 2.0;  // 适度奖励
                    }
                    // 保持高成本敏感度 (2.0)，在计算时间允许的情况下全力省钱
                    currentBetaCost = BETA_COST; 
                }

                double tau = pheromone[task.getId()][c.vm.getType()];

                // 概率公式 (固定指数，简化模型)
                c.prob = Math.pow(tau, ALPHA) 
                       * Math.pow(etaTime, BETA_TIME) 
                       * Math.pow(etaCost, currentBetaCost) 
                       * localityBonus;

                // [关键修复] 4. 双模态剪枝 (Dual-Mode Pruning)
                if (finish > limit + Evaluate.E) {
                    if (lambda >= 0.9) {
                        c.prob = 0; // 严格模式：超时即死 (Montage 必须严格)
                    } else {
                        c.prob *= 0.01; // 柔性模式：允许微量违规 (LIGO 弹性大)
                    }
                }

                sumProb += c.prob;
            }

            // 轮盘赌选择
            Candidate selected = null;
            if (sumProb <= 1e-9) {
                // 如果所有概率都为0 (通常在严格模式下发生)，选择完成时间最早的兜底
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

        private List<Candidate> getCandidates(Task task) {
            List<Candidate> list = new ArrayList<>();
            Set<VM> checked = new HashSet<>();
            // 1. 父节点 VM (优先评估)
            for (Edge in : task.getInEdges()) {
                Allocation pAlloc = solution.getRevMapping().get(in.getSource());
                if (pAlloc != null && pAlloc.getVM() != null) {
                    VM pVM = pAlloc.getVM();
                    if (!checked.contains(pVM)) {
                        evaluateAndAdd(list, task, pVM, false, true);
                        checked.add(pVM);
                    }
                }
            }
            // 2. 现有 VM (选择前10个或者性能最强的)
            int count = 0;
            for (VM vm : solution.keySet()) {
                if (!checked.contains(vm)) {
                    if (count < 10 || vm.getType() >= VM.FASTEST - 2) { 
                        evaluateAndAdd(list, task, vm, false, false);
                        checked.add(vm);
                        count++;
                    }
                }
            }
            // 3. 新 VM (所有类型各一个)
            for (int type = 0; type < VM.TYPE_NO; type++) {
                evaluateAndAdd(list, task, new VM(type), true, false);
            }
            return list;
        }

        private void evaluateAndAdd(List<Candidate> list, Task task, VM vm, boolean isNew, boolean isParent) {
            double est = solution.calcEST(task, vm);
            double exec = task.getTaskSize() / vm.getSpeed();
            double finish = est + exec;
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
            list.add(new Candidate(vm, isNew, isParent, est, finish, addedCost));
        }
    }

    private class Candidate {
        VM vm;
        boolean isNew;
        boolean isParentVM;
        double est;
        double finishTime;
        double addedCost;
        double prob;

        public Candidate(VM vm, boolean isNew, boolean isParent, double est, double finish, double cost) {
            this.vm = vm;
            this.isNew = isNew;
            this.isParentVM = isParent;
            this.est = est;
            this.finishTime = finish;
            this.addedCost = cost;
        }
    }
}