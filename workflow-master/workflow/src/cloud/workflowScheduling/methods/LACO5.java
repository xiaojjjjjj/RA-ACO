package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;
import cloud.workflowScheduling.setting.*;

/**
 * LACO5: Hybrid Physics-Aware ACO with Dual-Pheromone & Toxin Mechanism
 * 
 * 融合创新点：
 * 1. [From LACO4] 刚性感知启发式 (Rigidity Pressure): 优先调度传输瓶颈任务。
 * 2. [From LACO4] 粘性费洛蒙 (Sticky Pheromone): 显式奖励同机部署。
 * 3. [From LACO4] ProLiS4 集成: 利用 Slack Removal 剔除虚假松弛。
 * 4. [From LACO3] 毒素机制 (Toxin): 负反馈惩罚导致超时的路径。
 */
public class LACO5 implements Scheduler {
    // === 参数设置 ===
    private static final double ALPHA = 1.0;  // 标准费洛蒙权重
    private static final double BETA = 2.0;   // 启发式权重
    private static final double GAMMA = 2.5;  // 粘性权重 (Sticky)
    private static final double DELTA = 2.0;  // 毒素权重 (Toxin) - 负反馈
    
    private static final double EVAP_RATIO = 0.8;
    private static final int NO_OF_ITE = 50;
    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);
    private static final int NO_OF_ANTS = 20;
    
    // === 矩阵 ===
    private double[][] pheromone;       // [正] 标准次序
    private double[][] stickyPheromone; // [正] 粘性同机
    private double[][] toxin;           // [负] 毒素 (斥力)
    
    private double[] rigidityHeuristic; // 混合刚性启发式
    
    private Workflow wf;
    private ProLiS4 proLis4 = new ProLiS4(1.5); // 使用 ProLiS4 (Slack Removal)
    private double epsilonDeadline;
    
    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        int size = wf.size();
        
        // 1. 初始化矩阵
        pheromone = new double[size][size];
        stickyPheromone = new double[size][size];
        toxin = new double[size][size];
        
        for(int i = 0; i < size; i++) {
            for(int j = 0; j < size; j++) {
                pheromone[i][j] = 1.0;
                stickyPheromone[i][j] = 1.0; 
                toxin[i][j] = 1.0; // 初始无毒
            }
        }

        // 2. 预计算：混合刚性启发式 (来自 LACO4 的逻辑)
        wf.calcPURank(proLis4.getTheta());
        double fastestSpeed = VM.SPEEDS[VM.FASTEST];
        rigidityHeuristic = new double[size];
        
        for(Task t : wf) {
            double maxInEdgeTime = 0;
            for(Edge e : t.getInEdges()) {
                double transTime = e.getDataSize() / (double)VM.NETWORK_SPEED;
                if(transTime > maxInEdgeTime) maxInEdgeTime = transTime;
            }
            double elasticTime = t.getTaskSize() / fastestSpeed;
            double rigidityPressure = maxInEdgeTime / (elasticTime + 0.0001);
            
            // Heuristic = (RigidityPressure + 0.5) * PURank
            rigidityHeuristic[t.getId()] = (rigidityPressure + 0.5) * t.getpURank();
        }

        // 3. 迭代主循环
        Benchmarks bench = new Benchmarks(wf);
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        Ant gbAnt = null; // Global Best
        
        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
            
            // 动态截止期
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() +
                    (maxMakespan - wf.getDeadline()) * Math.pow((1-(double)iterIndex/NO_OF_EPSILON_ITE), 4);
            
            Ant lbAnt = null; // Local Best
            Ant[] ants = new Ant[NO_OF_ANTS];
            
            // --- 3.1 蚂蚁构建解 ---
            for(int antId = 0; antId < NO_OF_ANTS; antId++){
                ants[antId] = new Ant();
                ants[antId].constructASolution(); 
                
                // 记录本轮最优 (仅考虑满足 epsilonDeadline 的)
                // 注意：由于引入了毒素，这里对 Valid 解的要求更严格
                if (ants[antId].solution.calcMakespan() <= epsilonDeadline + 0.0001) {
                    if(lbAnt == null || ants[antId].solution.calcCost() < lbAnt.solution.calcCost())
                        lbAnt = ants[antId];
                }
                
                // [LACO3 特性] 负反馈更新：若严重超时，立即释放毒素
                // 如果解完全不可用 (超过真实 Deadline)，说明这条路径有毒
                if (ants[antId].solution.calcMakespan() > wf.getDeadline()) {
                    ants[antId].releaseToxin();
                }
            }
            
            // --- 3.2 费洛蒙挥发 (正向挥发) ---
            for(int i = 0; i < size; i++) {
                for(int j = 0; j < size; j++) {
                    pheromone[i][j] *= EVAP_RATIO;
                    stickyPheromone[i][j] *= EVAP_RATIO;
                    // 注意：毒素不挥发，或者缓慢自然衰减(视策略而定)，这里让它自然积累以保持警示
                }
            }
            
            // --- 3.3 费洛蒙更新 (Deposit) ---
            Ant bestIterAnt = (gbAnt != null && random() > 0.9) ? gbAnt : lbAnt;
            if (bestIterAnt != null) {
                bestIterAnt.releasePheromone(); // 释放标准和粘性费洛蒙
            }
            
            // 限制范围
            limitMatrix(pheromone, 0.2, 1.0);
            limitMatrix(stickyPheromone, 0.2, 5.0); // 粘性上限可以高一点
            limitMatrix(toxin, 1.0, 10.0);          // 毒素范围 [1, 10]
            
            // 更新全局最优
            if (lbAnt != null) {
                if(gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
                    gbAnt = lbAnt;
                    System.out.printf("Iter %d: Cost=%.2f, Time=%.2f (New Best)\n", 
                            iterIndex, gbAnt.getSolution().calcCost(), gbAnt.getSolution().calcMakespan());
                }
            }
        }
        
        return (gbAnt != null) ? gbAnt.getSolution() : null;
    }
    
    private void limitMatrix(double[][] mat, double min, double max) {
        int size = mat.length;
        for(int i=0; i<size; i++){
            for(int j=0; j<size; j++){
                if(mat[i][j] > max) mat[i][j] = max;
                else if(mat[i][j] < min) mat[i][j] = min;
            }
        }
    }
    
    // =============================================================
    // 内部类：蚂蚁 (Ant)
    // =============================================================
    private class Ant {
        private Solution solution;
        private int[] taskIdList = new int[wf.size()];
        
        public Solution constructASolution(){
            List<Task> L = new ArrayList<Task>(); 
            List<Task> S = new ArrayList<Task>(); 
            S.add(wf.get(0));       

            for(Task t : wf) t.setTopoCount(0);
            
            int tIndex = 0;
            while(S.size() > 0){
                Task task;       
                if(tIndex == 0) 
                    task = S.remove(0); 
                else
                    task = chooseNextTask(taskIdList[tIndex-1], S); 
                
                taskIdList[tIndex] = task.getId();
                tIndex++;
                L.add(task);
                
                for(Edge e : task.getOutEdges()){
                    Task child = e.getDestination();
                    child.setTopoCount(child.getTopoCount() + 1);
                    if(child.getTopoCount() == child.getInEdges().size())
                        S.add(child);       
                }
            }

            // 使用 ProLiS4 (Slack Removal) 构建
            solution = proLis4.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        // --- 核心选择逻辑：四维决策 (次序 + 刚性 + 粘性 - 毒素) ---
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            double sum = 0;
            double[] probs = new double[S.size()];
            
            for (int k = 0; k < S.size(); k++) {
                Task nextTask = S.get(k);
                int nextId = nextTask.getId();
                
                // 1. 标准费洛蒙 (Tau)
                double tau = pow(pheromone[curTaskId][nextId], ALPHA);
                
                // 2. 混合刚性启发式 (Eta)
                double eta = pow(rigidityHeuristic[nextId], BETA);
                
                // 3. 粘性费洛蒙 (Rho)
                double rhoVal = 1.0;
                boolean hasDependency = false;
                for (Edge e : nextTask.getInEdges()) {
                    if (e.getSource().getId() == curTaskId) {
                        hasDependency = true;
                        break;
                    }
                }
                if (hasDependency) rhoVal = stickyPheromone[curTaskId][nextId];
                double rho = pow(rhoVal, GAMMA);
                
                // 4. [LACO3 融合] 毒素因子 (Toxin)
                // 毒素作为分母，排斥坏路径
                double tox = pow(toxin[curTaskId][nextId], DELTA);
                
                // 综合概率公式
                probs[k] = (tau * eta * rho) / tox;
                sum += probs[k];
            }
            
            double slice = sum * random();
            double acc = 0;         
            for (int k = 0; k < S.size(); k++) {
                acc += probs[k];
                if (acc >= slice) return S.remove(k);
            }
            return S.remove(S.size() - 1);
        }
        
        // 正反馈释放
        public void releasePheromone() {
            // 1. 更新标准费洛蒙
            double globalReward = 1.0 / solution.calcCost() + 0.5;
            for(int i = 0; i < taskIdList.length - 1; i++) {
                pheromone[taskIdList[i]][taskIdList[i+1]] += globalReward;
            }
            
            // 2. 更新粘性费洛蒙 (LACO4 逻辑)
            HashMap<Task, Allocation> mapping = solution.getRevMapping();
            for(Task parent : wf) {
                for(Edge edge : parent.getOutEdges()) {
                    Task child = edge.getDestination();
                    int u = parent.getId();
                    int v = child.getId();
                    Allocation allocU = mapping.get(parent);
                    Allocation allocV = mapping.get(child);
                    
                    if(allocU != null && allocV != null) {
                        if (allocU.getVM() == allocV.getVM()) {
                            double rigidTimeSaved = edge.getDataSize() / (double)VM.NETWORK_SPEED;
                            double normFactor = wf.get(0).getTaskSize() / VM.SPEEDS[VM.FASTEST] + 1.0;
                            double stickyReward = (rigidTimeSaved / normFactor) + 0.5;
                            stickyPheromone[u][v] += stickyReward;
                        }
                    }
                }
            }
        }
        
        // [LACO3 融合] 负反馈释放
        public void releaseToxin() {
            double makespan = solution.calcMakespan();
            double deadline = wf.getDeadline();
            
            // 计算违约程度
            double violationRatio = (makespan - deadline) / deadline;
            if (violationRatio < 0) return; // 没超时就不放毒
            
            // 毒素强度
            double poison = 1.0 + violationRatio;
            
            // 在路径上撒毒
            for(int i = 0; i < taskIdList.length - 1; i++) {
                int u = taskIdList[i];
                int v = taskIdList[i+1];
                toxin[u][v] += poison * 0.1; // 缓慢积累
            }
        }

        public Solution getSolution() {
            return solution;
        }

        @Override
        public String toString() {
            return "Ant [cost=" + solution.calcCost() + ", makespan=" + solution.calcMakespan()+ "]";
        }
    }
}