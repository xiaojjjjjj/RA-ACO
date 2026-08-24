
//自适应网络刚性感知的蚁群调度算法
package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

/**
 * SRS-ACO Adaptive V2 (Final Optimized)
 * 修正点：
 * 1. 调整 CCR 阈值：只要 CCR > 0.5，直接 Lambda = 1.0 (恢复 Montage 的巅峰效果)。
 * 2. 可行性筛选：Lambda 高时使用严格剪枝 (prob=0)，Lambda 低时使用柔性剪枝。
 * 3. 强力粘性：数据密集型任务强制 10倍 数据局部性奖励。
 */
public class SRS_ACO_Adaptive implements Scheduler {

    // --- ACO 参数 ---
    private static final int NO_OF_ANTS = 15;
    private static final int MAX_ITERATIONS = 50;
    private static final double ALPHA = 1.0;
    private static final double BETA_BASE = 3.0;
    private static final double RHO = 0.1;
    private static final double RHO_PENALTY = 0.2;
    private static final double Q = 500.0;

    private Workflow wf;
    private Map<Integer, Double> srsSubDeadlines;
    private double[][] pheromone;
    private double lambda; // 自适应因子

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        this.srsSubDeadlines = new HashMap<>();
        
        // 1. 预处理
        initSRSParams();
        initPheromones();

        Solution globalBest = null;

        // 种子注入 (ProLiS)
        Solution seed = new ProLiS_SRS(2.0).schedule(wf);
        if (seed.validate(wf) && seed.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
            globalBest = seed;
            updatePheromones(Collections.emptyList(), seed);
        }

        // 2. 迭代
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

            updatePheromones(ants, iterBest != null ? iterBest : globalBest);
            
            if (iterBest == null) {
                evaporateGlobal(0.2); 
            }
        }

        if (globalBest == null) {
            System.out.println("ACO failed, returning seed.");
            return seed;
        }
        return globalBest;
    }

    // --- 修正1: 更激进的 Lambda 映射 ---
    private void initSRSParams() {
        wf.calcPURank(2.0);
        double cpLength = wf.get(0).getpURank();
        double ratio = wf.getDeadline() / cpLength;

        double ccr = calculateCCR(wf);

        // 【关键修改】：降低 Lambda=1.0 的门槛
        // Montage 的 CCR 通常在 0.5~0.8 之间，必须让它达到 1.0 才能触发严格模式
        if (ccr >= 0.5) {
            lambda = 1.0; // 数据密集型：全开
        } else if (ccr <= 0.1) {
            lambda = 0.0; // 计算密集型：关闭
        } else {
            lambda = (ccr - 0.1) / 0.4; // 中间过渡
        }

        for (Task task : wf) {
            double naturalFinish = cpLength - task.getpURank() + task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            double subDeadline = naturalFinish * ratio;

            double maxNetwork = 0;
            for (Edge e : task.getOutEdges()) {
                maxNetwork = Math.max(maxNetwork, e.getDataSize() / VM.NETWORK_SPEED);
            }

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
    /**
     * 初始化信息素矩阵
     * 功能：为所有任务-VM类型对初始化信息素浓度，初始值均为1.0，保证蚂蚁初始探索的公平性
     */
    private void initPheromones() {
        pheromone = new double[wf.size()][VM.TYPE_NO];
        for (int i = 0; i < wf.size(); i++) Arrays.fill(pheromone[i], 1.0);
    }
    /**
     * 信息素更新方法：包含全局蒸发、最优解奖励、无效解惩罚三个核心步骤
     * @param ants 本次迭代的蚂蚁列表，用于惩罚无效解
     * @param best 本次迭代/全局的最优解，用于奖励优质解
     */
    private void updatePheromones(List<Ant> ants, Solution best) {
    	 // 步骤1：全局信息素蒸发，使用默认蒸发率RHO，防止信息素无限累积，保证算法探索性
        evaporateGlobal(RHO);
     // 步骤2：若存在最优解，为最优解对应的任务-VM分配对添加信息素奖励
        if (best != null) {
        	// 计算信息素奖励值：Q / 最优解的成本（成本越低，奖励越高）
            double reward = Q / best.calcCost();
         // 遍历最优解的任务-分配映射关系
            for (Map.Entry<Task, Allocation> e : best.getRevMapping().entrySet()) {
            	// 若分配的VM不为null（有效分配），则增加对应信息素浓度
                if (e.getValue().getVM() != null)
                    pheromone[e.getKey().getId()][e.getValue().getVM().getType()] += reward;
            }
        }
        // 步骤3：惩罚无效解：遍历本次迭代的所有蚂蚁，对超出子截止时间的分配进行信息素惩罚
        for (Ant ant : ants) {
        	// 若蚂蚁的解超出工作流总截止时间（无效解）
            if (ant.solution.calcMakespan() > wf.getDeadline()) {
            	// 遍历蚂蚁解的任务-分配映射关系
                for (Map.Entry<Task, Allocation> e : ant.solution.getRevMapping().entrySet()) {
                    Task t = e.getKey();
                    // 若任务的完成时间超出其SRS子截止时间，对该任务-VM分配对进行信息素惩罚
                    if (e.getValue().getFinishTime() > srsSubDeadlines.get(t.getId())) {
                        pheromone[t.getId()][e.getValue().getVM().getType()] *= (1.0 - RHO_PENALTY);
                    }
                }
            }
        }
    }
    /**
     * 全局信息素蒸发方法：按指定蒸发率降低所有任务-VM对的信息素浓度
     * @param rate 信息素蒸发率（0.0~1.0）
     */
    private void evaporateGlobal(double rate) {
        for(int i=0; i<wf.size(); i++)
            for(int j=0; j<VM.TYPE_NO; j++)
                pheromone[i][j] *= (1.0 - rate);
    }
    /**
     * 内部类：Ant（蚂蚁）
     * 功能：单只蚂蚁的行为定义，负责独立构建一个完整的工作流调度解
     */
    private class Ant {
        Solution solution = new Solution();
        /**
         * 蚂蚁构建调度解的核心方法：按任务优先级排序，依次为每个任务分配VM
         * @return 蚂蚁构建完成的调度解
         */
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
        /**
         * 出口任务专用处理方法：计算出口任务的最早开始时间，分配到最快VM
         * @param task 出口任务对象
         */
        private void finalizeExit(Task task) {
             double maxFinish = 0;
             for(Edge in : task.getInEdges()) {
                 Allocation a = solution.getRevMapping().get(in.getSource());
                 if(a != null) maxFinish = Math.max(maxFinish, a.getFinishTime());
             }
             solution.addTaskToVM(new VM(VM.FASTEST), task, maxFinish, true);
        }
        /**
         * 普通任务的VM选择方法：基于信息素和启发式信息，通过轮盘赌法选择最优VM
         * @param task 待分配VM的普通任务
         */
        private void selectVM(Task task) {
            List<Candidate> candidates = getCandidates(task);
            
            double estFast = solution.calcEST(task, null);
            double limit = srsSubDeadlines.get(task.getId());
            double execFast = task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            
            double mu = 0.0;
            if (limit - estFast <= 0) mu = 1.0; 
            else mu = execFast / (limit - estFast);
            mu = Math.max(0, Math.min(1, mu));

            double betaTime = BETA_BASE * Math.pow(1 + mu, 3); 
            double betaCost = BETA_BASE * Math.pow(1 - mu, 2);

            // 【修正2】: 如果是数据密集型 (Lambda >= 0.9)，人为增加时间紧迫感
            // 确保蚂蚁不会因为一时不急而乱跑
            if (lambda >= 0.9 && mu < 0.6) {
                betaTime *= 2.0; 
            }

            double sumProb = 0.0;

            for (Candidate c : candidates) {
                double finish = c.finishTime;
                
                // 边际成本 (填补空隙 Bonus)
                double etaCost = (c.addedCost <= 0.001) ? 1000.0 : (1.0 / (c.addedCost + 0.01));
                double etaTime = 1.0 / (finish + 0.0001);

                // 【修正3】: 超强数据局部性奖励
                // 只有当 Lambda 很高时，才给予 10倍 奖励。LIGO 不受影响。
                double localityBonus = 1.0;
                if (c.isParentVM) {
                    localityBonus = (lambda >= 0.9) ? 10.0 : 2.0;
                }

                double tau = pheromone[task.getId()][c.vm.getType()];

                c.prob = Math.pow(tau, ALPHA) 
                       * Math.pow(etaTime, betaTime) 
                       * Math.pow(etaCost, betaCost) 
                       * localityBonus;

                // 【修正4】: 双模态剪枝 (Dual-Mode Pruning)
                // 这里的逻辑至关重要：Montage 必须严格，LIGO 必须宽松
                if (finish > limit + Evaluate.E) {
                    if (lambda >= 0.9) {
                        c.prob = 0; // 严格模式：直接杀掉，恢复 Montage 效果
                    } else {
                        c.prob *= 0.01; // 柔性模式：LIGO 允许少量冒险
                    }
                }

                sumProb += c.prob;
            }

            Candidate selected = null;
            if (sumProb <= 1e-9) {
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
        /**
         * 获取当前任务的候选VM列表：按优先级筛选（父VM > 现有VM > 新VM），保证数据局部性
         * @param task 待分配VM的任务
         * @return 候选VM列表（封装为Candidate对象）
         */
        private List<Candidate> getCandidates(Task task) {
            List<Candidate> list = new ArrayList<>();
            Set<VM> checked = new HashSet<>();

            // 1. 父节点 VM (最重要的候选)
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
            // 2. 现有 VM (前10个或快的)
            int count = 0;
            for (VM vm : solution.keySet()) {// 遍历已经开启的具体实例（Instance）
                // 计算把任务放进这个具体实例，需要多付多少钱（边际成本）
                if (!checked.contains(vm)) {
                    if (count < 10 || vm.getType() >= VM.FASTEST - 2) { 
                        evaluateAndAdd(list, task, vm, false, false);
                        checked.add(vm);
                        count++;
                    }
                }
            }
            // 3. 新 VM
            for (int type = 0; type < VM.TYPE_NO; type++) {
                evaluateAndAdd(list, task, new VM(type), true, false);
            }
            return list;
        }
        /**
         * 评估候选VM并添加到候选列表：计算任务在该VM上的EST、完成时间、新增成本，封装为Candidate对象
         * @param list 候选VM列表
         * @param task 待分配的任务
         * @param vm 候选VM
         * @param isNew 是否为新创建的VM
         * @param isParent 是否为父任务的VM
         */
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
             // 看看加了任务后，租期变成了多少
                double newEnd = Math.max(oldEnd, finish);
                double start = solution.getVMLeaseStartTime(vm); 
                double newCost = Math.ceil((newEnd - start) / VM.INTERVAL) * vm.getUnitCost();
             // 【核心核心】：边际成本 = 新成本 - 旧成本
                // 如果利用了空隙，newCost == oldCost，所以 addedCost 为 0
                addedCost = Math.max(0, newCost - oldCost);
            }
            list.add(new Candidate(vm, isNew, isParent, est, finish, addedCost));
        }
    }
    /**
     * 内部类：Candidate（候选VM）
     * 功能：封装候选VM的相关信息，包括VM对象、是否为新VM、是否为父VM、EST、完成时间、新增成本、选择概率
     */
    private class Candidate {
        VM vm;
        boolean isNew;
        boolean isParentVM;
        double est;
        double finishTime;
        double addedCost;
        double prob;
        /**
         * 构造方法：初始化候选VM的所有属性
         * @param vm 候选VM对象
         * @param isNew 是否为新VM
         * @param isParent 是否为父VM
         * @param est 任务最早开始时间
         * @param finish 任务完成时间
         * @param cost 新增成本
         */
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