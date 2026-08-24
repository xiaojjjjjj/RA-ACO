package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

public class SRS_ACO implements Scheduler {

    // --- ACO 参数 ---
    private static final int NO_OF_ANTS = 15;        // 蚂蚁数量
    private static final int MAX_ITERATIONS = 50;    // 迭代次数
    private static final double ALPHA = 1.0;         // 信息素重要程度
    private static final double BETA_BASE = 2.0;     // 启发式重要程度基准
    private static final double RHO = 0.1;           // 全局挥发率
    private static final double RHO_PENALTY = 0.2;   // 惩罚挥发率
    private static final double Q = 100.0;           // 信息素常数

    // 全局变量
    private Workflow wf;
    private double globalRatio;
    // 刚性截止期表：TaskID -> SRS Deadline
    private Map<Integer, Double> srsSubDeadlines;
    // 信息素：pheromone[TaskID][VM_Type] 
    // 注意：为了收敛，信息素还是绑定在“类型”上，而不是具体实例上，否则搜索空间太大
    private double[][] pheromone; 

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        this.srsSubDeadlines = new HashMap<>();
        
        // 1. SRS 预处理：计算刚性截止期
        initSRSParams();
        // 2. 初始化信息素
        initPheromones();

        Solution globalBest = null;

        // 3. 迭代主循环
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            List<Ant> ants = new ArrayList<>();
            Solution iterBest = null;

            for (int k = 0; k < NO_OF_ANTS; k++) {
                Ant ant = new Ant();
                Solution sol = ant.constructSolution();
                ants.add(ant);

                // 更新迭代最优和全局最优
                if (sol.validate(wf) && sol.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
                    if (iterBest == null || sol.calcCost() < iterBest.calcCost()) {
                        iterBest = sol;
                    }
                    if (globalBest == null || sol.calcCost() < globalBest.calcCost()) {
                        globalBest = sol;
                    }
                }
            }

            // 4. 信息素更新
            updatePheromones(ants, iterBest);
            
            // 打印日志监控收敛情况
            if (iter % 10 == 0 && globalBest != null) {
                System.out.printf("Iter %d: Cost=%.2f, Time=%.2f / %.2f\n", 
                    iter, globalBest.calcCost(), globalBest.calcMakespan(), wf.getDeadline());
            }
        }

        // 兜底策略：如果 ACO 没找到可行解，回退到 SRS 列表调度
        if (globalBest == null) {
            System.out.println("ACO failed to find valid solution, fallback to ProLiS_SRS.");
            return new ProLiS_SRS(2.0).schedule(wf);
        }

        return globalBest;
    }

    // --- Phase 1: SRS 预处理 ---
    private void initSRSParams() {
        wf.calcPURank(2.0); // 计算 PURank
        double cpLength = wf.get(0).getpURank();
        this.globalRatio = wf.getDeadline() / cpLength;

        for (Task task : wf) {
            // 原始 ProLiS 截止期
            double naturalFinish = cpLength - task.getpURank() + task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            double subDeadline = naturalFinish * globalRatio;

            // SRS 修正：扣除刚性传输时间
            double maxNetwork = 0;
            for (Edge e : task.getOutEdges()) {
                double tTime = e.getDataSize() / VM.NETWORK_SPEED;
                if (tTime > maxNetwork) maxNetwork = tTime;
            }

            if (globalRatio > 1.0) {
                subDeadline -= maxNetwork * (globalRatio - 1.0);
            }
            
            // 存入 Map
            srsSubDeadlines.put(task.getId(), Math.min(subDeadline, wf.getDeadline()));
        }
    }

    private void initPheromones() {
        int tasks = wf.size();
        int types = VM.TYPE_NO;
        pheromone = new double[tasks][types];
        for (int i = 0; i < tasks; i++) Arrays.fill(pheromone[i], 1.0);
    }

    // --- Phase 3: 信息素更新 ---
    private void updatePheromones(List<Ant> ants, Solution iterBest) {
        // 1. 挥发
        for(int i=0; i<wf.size(); i++)
            for(int j=0; j<VM.TYPE_NO; j++)
                pheromone[i][j] *= (1.0 - RHO);

        // 2. 奖励最优解 (增强)
        if (iterBest != null) {
            double reward = Q / iterBest.calcCost();
            for (Map.Entry<Task, Allocation> entry : iterBest.getRevMapping().entrySet()) {
                Task t = entry.getKey();
                Allocation a = entry.getValue();
                if (t.getId() < wf.size() && a.getVM() != null) {
                    pheromone[t.getId()][a.getVM().getType()] += reward;
                }
            }
        }

        // 3. 惩罚违约解 (SRS 负反馈)
        for (Ant ant : ants) {
            Solution s = ant.solution;
            if (s.calcMakespan() > wf.getDeadline()) {
                for (Map.Entry<Task, Allocation> entry : s.getRevMapping().entrySet()) {
                    Task t = entry.getKey();
                    Allocation a = entry.getValue();
                    double srsDeadline = srsSubDeadlines.get(t.getId());
                    
                    // 如果某个任务实际完成时间 > SRS刚性截止期，说明这里是瓶颈
                    if (a.getFinishTime() > srsDeadline) {
                         // 惩罚该类型的选择
                         pheromone[t.getId()][a.getVM().getType()] *= (1.0 - RHO_PENALTY);
                    }
                }
            }
        }
    }

    // --- 内部类：蚂蚁 ---
    private class Ant {
        Solution solution = new Solution();

        public Solution constructSolution() {
            // 必须按照拓扑序或 PURank 顺序构建
            List<Task> sortedTasks = new ArrayList<>(wf);
            Collections.sort(sortedTasks, new Task.PURankComparator());
            Collections.reverse(sortedTasks);

            for (Task task : sortedTasks) {
                if ("entry".equals(task.getName())) {
                    solution.addTaskToVM(new VM(VM.SLOWEST), task, 0, true);
                    continue;
                }
                if ("exit".equals(task.getName())) {
                    // Exit 节点只需依附在最后一个任务后
                    finalizeExit(task); 
                    continue;
                }
                selectVM(task);
            }
            return solution;
        }
        
        // 单独处理 exit 节点以闭合 makespan
        private void finalizeExit(Task exitTask) {
             double maxFinish = 0;
             for(Edge in : exitTask.getInEdges()) {
                 Allocation parentAlloc = solution.getRevMapping().get(in.getSource());
                 if(parentAlloc != null) maxFinish = Math.max(maxFinish, parentAlloc.getFinishTime());
             }
             // 虚拟分配
             VM dummy = new VM(VM.FASTEST); 
             solution.addTaskToVM(dummy, exitTask, maxFinish, true);
        }

        // 核心方法：为任务选择最佳 VM (复用或新建)
        private void selectVM(Task task) {
            List<Candidate> candidates = new ArrayList<>();
            
            // A. 收集候选者：所有已存在的 VM 实例
            for (VM existingVM : solution.keySet()) {
                candidates.add(new Candidate(existingVM, false));
            }
            // B. 收集候选者：所有类型的新 VM
            for (int type = 0; type < VM.TYPE_NO; type++) {
                candidates.add(new Candidate(new VM(type), true));
            }

            // 计算 SRS 紧迫度 mu
            // 估算基准：在最快 VM 上且无传输延迟的情况
            double idealEST = solution.calcEST(task, null); 
            double rigidDeadline = srsSubDeadlines.get(task.getId());
            double fastestExec = task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            
            double mu = 0.0;
            if (rigidDeadline - idealEST <= 0) mu = 1.0; // 极度紧迫
            else mu = (fastestExec) / (rigidDeadline - idealEST);
            mu = Math.max(0, Math.min(1, mu));

            // 动态权重
            double betaTime = BETA_BASE * Math.pow(1 + mu, 3); // 紧迫时指数级关注时间
            double betaCost = BETA_BASE * Math.pow(1 - mu, 2);

            double sumProb = 0.0;

            for (Candidate c : candidates) {
                // 1. 试探性计算时间 (EST, FinishTime)
                double est = solution.calcEST(task, c.vm);
                double execTime = task.getTaskSize() / c.vm.getSpeed();
                double finishTime = est + execTime;
                
                c.est = est;
                c.finishTime = finishTime;

                // 2. 试探性计算边际成本 (Marginal Cost)
                double addedCost = 0;
                if (c.isNew) {
                    // 新 VM：至少付 1 小时
                    addedCost = c.vm.getUnitCost(); 
                } else {
                    // 旧 VM：计算延长时间导致的额外 cost
                    double oldLeaseEnd = solution.getVMLeaseEndTime(c.vm);
                    double oldCost = solution.calcVMCost(c.vm); // 假设 solution.calcVMCost 能算当前的
                    
                    // 这里需要手动模拟新租期: max(旧结束, 新结束) - 旧开始
                    double oldLeaseStart = solution.getVMLeaseStartTime(c.vm);
                    // 考虑传输导致 LeaseStart 可能会提前 (receive data)
                    // 为简化计算，主要考虑 LeaseEnd 的延长
                    // 注意：Solution.calcVMCost 是基于 ceil(duration/3600)
                    double newLeaseEnd = Math.max(oldLeaseEnd, finishTime);
                    // 还需要考虑是否因为接收数据把 start 往前推了? (通常由 calcEST 处理了时间，但 cost 要看 lease)
                    // 简化：只看 duration 变化
                    double newDuration = newLeaseEnd - oldLeaseStart;
                    double newCost = Math.ceil(newDuration / VM.INTERVAL) * c.vm.getUnitCost();
                    addedCost = Math.max(0, newCost - oldCost);
                }

                // 3. 计算启发式值
                // 时间启发式：越快越好
                double etaTime = 1.0 / (finishTime + 0.0001); // 这里的 finishTime 是绝对时间，越小越好
                
                // 成本启发式：增加成本越少越好 (如果 addedCost 为 0，给予极大奖励)
                double etaCost = 1.0 / (addedCost + 0.01); 

                // 信息素：基于 VM 类型
                double tau = pheromone[task.getId()][c.vm.getType()];

                // 概率公式
                c.prob = Math.pow(tau, ALPHA) * Math.pow(etaTime, betaTime) * Math.pow(etaCost, betaCost);
                
                // 强制修正：如果这台机器会导致严重超时，概率置0 (SRS剪枝)
                if (finishTime > rigidDeadline + Evaluate.E && mu > 0.8) {
                    c.prob = 0;
                }

                sumProb += c.prob;
            }

            // 轮盘赌选择
            Candidate selected = null;
            if (sumProb <= 0) {
                // 无路可走，选最早完成的 (EFT)
                selected = candidates.stream().min(Comparator.comparingDouble(c -> c.finishTime)).orElse(candidates.get(0));
            } else {
                double r = Math.random() * sumProb;
                double p = 0;
                for (Candidate c : candidates) {
                    p += c.prob;
                    if (r <= p) {
                        selected = c;
                        break;
                    }
                }
                if (selected == null) selected = candidates.get(candidates.size()-1);
            }

            // 执行分配
            solution.addTaskToVM(selected.vm, task, selected.est, true);
        }
    }

    // 辅助类：用于评估每个 VM 选项
    private class Candidate {
        VM vm;
        boolean isNew;
        double est;
        double finishTime;
        double prob;

        public Candidate(VM vm, boolean isNew) {
            this.vm = vm;
            this.isNew = isNew;
        }
    }
}



