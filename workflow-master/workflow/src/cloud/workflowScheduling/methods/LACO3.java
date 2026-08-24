package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;

import cloud.workflowScheduling.setting.*;

/**
 * LACO3: Physics-Aware & Negative-Feedback ACO
 * 
 * 核心创新点：
 * 1. Physics-Aware Heuristic (物理感知启发式): 
 *    引入 CCR (通信计算比) 因子，识别 I/O 刚性任务，引导蚂蚁优化排序。
 * 2. Negative Feedback Mechanism (负反馈机制):
 *    引入 Toxin (毒素) 矩阵，对导致 Deadline Miss 的路径进行惩罚，加速收敛。
 * 3. ProLiS3 Integration:
 *    使用 ProLiS3 作为高性能解码器。
 */
public class LACO3 implements Scheduler {
    // --- 参数设置 ---
    private static final double ALPHA = 1.0;        // 信息素权重
    private static final double BETA = 2.0;         // 启发式权重
    private static final double GAMMA = 2.0;        // [创新] 毒素权重 (Repulsion Factor)
    private static final double EVAP_RATIO = 0.8;   
    private static final int NO_OF_ITE = 50;        
    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);
    private static final int NO_OF_ANTS = 20;
    
    private double[][] pheromone; 
    private double[][] toxin;       // [创新] 毒素矩阵
    private double[] heuristic;     // [创新] 物理感知启发式
    
    private Workflow wf;
    private ProLiS3 pds = new ProLiS3(1.5); // 调用 ProLiS3
    
    private double epsilonDeadline;
    
    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        int size = wf.size();
        
        // 1. 初始化矩阵
        pheromone = new double[size][size];
        toxin = new double[size][size]; 
        heuristic = new double[size];
        
        for(int i = 0; i < size; i++) {
            for(int j = 0; j < size; j++) {
                pheromone[i][j] = 1.0;
                toxin[i][j] = 1.0; // 初始无毒
            }
        }

        // 2. 初始化物理感知启发式 (Physics-Aware Heuristic)
        wf.calcPURank(pds.getTheta()); 
        initPhysicsAwareHeuristic();

        Benchmarks bench = new Benchmarks(wf);
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        
        Ant gbAnt = null;
        
        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
            
            // 动态截止期 (Epsilon Constraint)
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() +
                    (maxMakespan - wf.getDeadline()) * Math.pow((1 - (double)iterIndex/NO_OF_EPSILON_ITE), 4);
            
            Ant lbAnt = null;
            
            // 3. 蚂蚁构建解
            for(int antId = 0; antId < NO_OF_ANTS; antId++){
                Ant ant = new Ant();
                ant.constructASolution();
                
                // 更新本轮最优 (仅考虑满足 epsilonDeadline 的可行解)
                if (ant.solution.calcMakespan() <= epsilonDeadline + 0.0001) {
                    if (lbAnt == null || ant.solution.calcCost() < lbAnt.solution.calcCost()) {
                        lbAnt = ant;
                    }
                }
                
                // [创新] 负反馈更新：若严重超时，释放毒素
                if (ant.solution.calcMakespan() > wf.getDeadline()) {
                    ant.releaseToxin();
                }
            }
            
            // 4. 信息素更新 (正反馈)
            for(int j = 0; j < size; j++)   
                for(int i = 0; i < size; i++)
                    pheromone[j][i] *= EVAP_RATIO;
            
            // 混合增强策略
            if(gbAnt != null && random() > 0.3) 
                gbAnt.releasePheromone();
            else if (lbAnt != null)
                lbAnt.releasePheromone();
                
            // 限制范围
            for(int j = 0; j < size; j++){
                for(int i = 0; i < size; i++){
                    if(pheromone[j][i] > 1.0) pheromone[j][i] = 1.0;
                    else if(pheromone[j][i] < 0.2) pheromone[j][i] = 0.2;
                }
            }
            
            // 更新全局最优
            if (lbAnt != null) {
                if (gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)) {
                    gbAnt = lbAnt;
                    System.out.printf("Iter %d: Cost=%.2f, Time=%.2f (New Best)\n", 
                            iterIndex, gbAnt.getSolution().calcCost(), gbAnt.getSolution().calcMakespan());
                }
            }
        }
        
        return (gbAnt != null) ? gbAnt.getSolution() : null;
    }
    
    /**
     * [创新实现] 计算 Physics-Aware Heuristic
     * 公式: H_i = pURank_i * (1 + 0.5 * log(1 + CCR))
     * 目的: 提高 I/O 密集型任务的优先级，让它们尽早占据有利资源
     */
    private void initPhysicsAwareHeuristic() {
        double maxSpeed = VM.SPEEDS[VM.FASTEST];
        
        for(Task t : wf) {
            double pURank = t.getpURank();
            
            // 计算通信计算比 (CCR)
            double totalTransfer = 0;
            for(Edge e : t.getOutEdges()) {
                totalTransfer += e.getDataSize();
            }
            double avgExec = t.getTaskSize() / (maxSpeed / 2.0); 
            
            double ccr = (avgExec > 0) ? (totalTransfer / VM.NETWORK_SPEED) / avgExec : 0;
            
            // 刚性加权因子
            double physicsFactor = 1.0 + 0.5 * Math.log10(1 + ccr);
            
            heuristic[t.getId()] = pURank * physicsFactor;
        }
    }
    
    private class Ant {
        private Solution solution;
        private int[] taskIdList = new int[wf.size()];
        
        public Ant(){ }
        
        public Solution constructASolution(){
            List<Task> L = new ArrayList<Task>();
            List<Task> S = new ArrayList<Task>(); // Ready tasks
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
                    child.setTopoCount(child.getTopoCount()+1);
                    if(child.getTopoCount() == child.getInEdges().size())   
                        S.add(child);                   
                }
            }

            // [关键] 调用 ProLiS3 进行 VM 分配
            solution = pds.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        /**
         * [创新] 带毒素的概率选择公式
         * P = (tau^alpha * eta^beta) / (toxin^gamma)
         */
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            double[] probs = new double[S.size()];
            double sum = 0;     
            
            for (int i = 0; i < S.size(); i++) {
                Task t = S.get(i);
                double tau = pheromone[curTaskId][t.getId()]; 
                double eta = heuristic[t.getId()];            
                double tox = toxin[curTaskId][t.getId()];     // 分母排斥项
                
                double p = (Math.pow(tau, ALPHA) * Math.pow(eta, BETA)) 
                           / Math.pow(tox, GAMMA);
                           
                probs[i] = p;
                sum += p;
            }
            
            double slice = sum * random();
            double k = 0;           
            for (int i = 0; i < S.size(); i++) {
                k += probs[i];
                if (k >= slice) return S.remove(i);
            }
            return S.remove(S.size() - 1);
        }
        
        public void releasePheromone() {
            double value = 100.0 / (solution.calcCost() + 1.0); 
            for(int i = 0; i < taskIdList.length - 1; i++)
                pheromone[taskIdList[i]][taskIdList[i+1]] += value * 0.1; 
        }
        
        // [创新] 负反馈释放毒素
        public void releaseToxin() {
            double makespan = solution.calcMakespan();
            double deadline = wf.getDeadline();
            double violationRatio = (makespan - deadline) / deadline;
            if (violationRatio < 0) violationRatio = 0;
            
            // 毒素强度与违约程度成正比
            double poison = 1.0 + violationRatio; 
            
            for(int i = 0; i < taskIdList.length - 1; i++) {
                toxin[taskIdList[i]][taskIdList[i+1]] += poison * 0.1;
                if(toxin[taskIdList[i]][taskIdList[i+1]] > 10.0)
                    toxin[taskIdList[i]][taskIdList[i+1]] = 10.0;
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