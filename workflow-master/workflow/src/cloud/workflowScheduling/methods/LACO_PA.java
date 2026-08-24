//package cloud.workflowScheduling.methods;
//
//import static java.lang.Math.*;
//import java.util.*;
//
//import cloud.workflowScheduling.setting.*;
//
///**
// * 改进版 LACO (LACO_PA)
// * 创新点：
// * 1. Physics-Aware Heuristic (物理感知启发式): 结合 CCR 识别 I/O 密集型任务。
// * 2. Negative Feedback (负反馈): 引入毒素机制惩罚超时路径。
// * 3. ProLiS_SRS Decoder: 使用改进后的 ProLiS 进行 VM 分配。
// */
//public class LACO_PA implements Scheduler {
//    // --- 参数设置 ---
//    private static final double ALPHA = 1.0;        
//    private static final double BETA = 2.0;         
//    private static final double GAMMA = 2.0;        // [新增] 毒素重要度
//    private static final double EVAP_RATIO = 0.8;   
//    private static final int NO_OF_ITE = 50;        
//    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);
//    private static final int NO_OF_ANTS = 20;
//    
//    private double[][] pheromone; 
//    private double[][] toxin;       // [新增] 毒素矩阵
//    private double[] heuristic;     // [改进] 物理感知启发式
//    
//    private Workflow wf;
//    
//    // [关键] 使用改进版的 ProLiS_SRS 作为解码器
//    private ProLiS_SRS pds = new ProLiS_SRS(1.5); 
//    
//    private double epsilonDeadline;
//    
//    @Override
//    public Solution schedule(Workflow wf) {
//        this.wf = wf;
//        int size = wf.size();
//        
//        // 1. 初始化矩阵
//        pheromone = new double[size][size];
//        toxin = new double[size][size]; 
//        heuristic = new double[size];
//        
//        for(int i = 0; i < size; i++) {
//            for(int j = 0; j < size; j++) {
//                pheromone[i][j] = 1.0;
//                toxin[i][j] = 1.0;      // 初始毒素为1 (无影响)
//            }
//        }
//
//        // 2. [创新点1] 计算物理感知启发式信息
//        wf.calcPURank(pds.getTheta()); // 基础 pURank
//        initPhysicsAwareHeuristic();
//
//        Benchmarks bench = new Benchmarks(wf);
//        double maxMakespan = bench.getCheapSchedule().calcMakespan();
//        
//        Ant gbAnt = null;   // 全局最优
//        
//        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
//            
//            // 动态截止期策略
//            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
//                epsilonDeadline = wf.getDeadline();
//            else
//                epsilonDeadline = wf.getDeadline() +
//                    (maxMakespan - wf.getDeadline()) * Math.pow((1 - (double)iterIndex/NO_OF_EPSILON_ITE), 4);
//            
//            Ant lbAnt = null;   // 本轮最优
//            
//            // 3. 蚂蚁构建解
//            for(int antId = 0; antId < NO_OF_ANTS; antId++){
//                Ant ant = new Ant();
//                ant.constructASolution();
//                
//                // 记录本轮最优 (仅考虑满足 epsilonDeadline 的解)
//                if (ant.solution.calcMakespan() <= epsilonDeadline + 0.0001) {
//                    if (lbAnt == null || ant.solution.calcCost() < lbAnt.solution.calcCost()) {
//                        lbAnt = ant;
//                    }
//                }
//                
//                // [创新点2] 负反馈更新：如果解严重超时，释放毒素
//                if (ant.solution.calcMakespan() > wf.getDeadline()) {
//                    ant.releaseToxin();
//                }
//            }
//            
//            // 4. 信息素更新
//            for(int j = 0; j < size; j++)   
//                for(int i = 0; i < size; i++)
//                    pheromone[j][i] *= EVAP_RATIO;
//            
//            if(gbAnt != null && random() > 0.3) 
//                gbAnt.releasePheromone();
//            else if (lbAnt != null)
//                lbAnt.releasePheromone();
//                
//            // 限制信息素
//            for(int j = 0; j < size; j++){
//                for(int i = 0; i < size; i++){
//                    if(pheromone[j][i] > 1.0) pheromone[j][i] = 1.0;
//                    else if(pheromone[j][i] < 0.2) pheromone[j][i] = 0.2;
//                }
//            }
//            
//            // 更新全局最优
//            if (lbAnt != null) {
//                if (gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)) {
//                    gbAnt = lbAnt;
//                    System.out.printf("Iter %d: Cost=%.2f, Time=%.2f\n", 
//                            iterIndex, gbAnt.getSolution().calcCost(), gbAnt.getSolution().calcMakespan());
//                }
//            }
//        }
//        
//        return (gbAnt != null) ? gbAnt.getSolution() : null;
//    }
//    
//    /**
//     * [创新实现] 物理感知启发式初始化
//     */
//    private void initPhysicsAwareHeuristic() {
//        double maxSpeed = VM.SPEEDS[VM.FASTEST];
//        
//        for(Task t : wf) {
//            double pURank = t.getpURank();
//            
//            // 计算 CCR (出边数据量 / 计算量)
//            double totalTransfer = 0;
//            for(Edge e : t.getOutEdges()) {
//                totalTransfer += e.getDataSize();
//            }
//            double avgExec = t.getTaskSize() / (maxSpeed / 2.0); 
//            
//            double ccr = (avgExec > 0) ? (totalTransfer / VM.NETWORK_SPEED) / avgExec : 0;
//            
//            // 刚性加权：CCR 越大，heuristic 越大，蚂蚁越倾向于先处理
//            double physicsFactor = 1.0 + 0.5 * Math.log10(1 + ccr);
//            
//            heuristic[t.getId()] = pURank * physicsFactor;
//        }
//    }
//    
//    private class Ant {
//        private Solution solution;
//        private int[] taskIdList = new int[wf.size()];
//        
//        public Ant(){ }
//        
//        public Solution constructASolution(){
//            List<Task> L = new ArrayList<Task>();
//            List<Task> S = new ArrayList<Task>(); 
//            S.add(wf.get(0));       
//
//            for(Task t : wf) t.setTopoCount(0);
//            
//            int tIndex = 0;
//            while(S.size() > 0){
//                Task task;       
//                if(tIndex == 0)   
//                    task = S.remove(0); 
//                else
//                    task = chooseNextTask(taskIdList[tIndex-1], S);
//                
//                taskIdList[tIndex] = task.getId();
//                tIndex++;
//                L.add(task);
//                
//                for(Edge e : task.getOutEdges()){
//                    Task child = e.getDestination();
//                    child.setTopoCount(child.getTopoCount()+1);
//                    if(child.getTopoCount() == child.getInEdges().size())   
//                        S.add(child);                   
//                }
//            }
//
//            // [关键] 调用 ProLiS_SRS 进行 VM 分配
//            solution = pds.buildViaTaskList(wf, L, epsilonDeadline);
//            return solution;
//        }
//        
//        private Task chooseNextTask(int curTaskId, List<Task> S) {
//            double[] probs = new double[S.size()];
//            double sum = 0;     
//            
//            for (int i = 0; i < S.size(); i++) {
//                Task t = S.get(i);
//                double tau = pheromone[curTaskId][t.getId()]; 
//                double eta = heuristic[t.getId()];            
//                double tox = toxin[curTaskId][t.getId()];     // 负反馈
//                
//                // 概率公式：引入毒素作为分母
//                double p = (Math.pow(tau, ALPHA) * Math.pow(eta, BETA)) 
//                           / Math.pow(tox, GAMMA);
//                           
//                probs[i] = p;
//                sum += p;
//            }
//            
//            double slice = sum * random();
//            double k = 0;           
//            for (int i = 0; i < S.size(); i++) {
//                k += probs[i];
//                if (k >= slice) return S.remove(i);
//            }
//            return S.remove(S.size() - 1);
//        }
//        
//        public void releasePheromone() {
//            double value = 1.0 / (solution.calcCost() + 0.00001) + 0.5; 
//            for(int i = 0; i < taskIdList.length - 1; i++)
//                pheromone[taskIdList[i]][taskIdList[i+1]] += value * 0.1; 
//        }
//        
//        // [创新实现] 负反馈：释放毒素
//        public void releaseToxin() {
//            double makespan = solution.calcMakespan();
//            double deadline = wf.getDeadline();
//            double violationRatio = (makespan - deadline) / deadline;
//            if (violationRatio < 0) violationRatio = 0;
//            
//            double poison = 1.0 + violationRatio; 
//            
//            for(int i = 0; i < taskIdList.length - 1; i++) {
//                toxin[taskIdList[i]][taskIdList[i+1]] += poison * 0.1;
//                if(toxin[taskIdList[i]][taskIdList[i+1]] > 10.0)
//                    toxin[taskIdList[i]][taskIdList[i+1]] = 10.0;
//            }
//        }
//
//        public Solution getSolution() {
//            return solution;
//        }
//    }
//}


package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;

import cloud.workflowScheduling.setting.*;

/**
 * LACO_PA (Physics-Aware & Negative-Feedback ACO)
 * 
 * 核心逻辑：
 * 1. 宏观层：利用蚁群算法搜索最优的任务拓扑排序 (Task Ordering)。
 *    - 创新点 A: 物理感知启发式 (Physics-Aware Heuristic)，引导优先处理 I/O 密集型任务。
 *    - 创新点 B: 负反馈机制 (Negative Feedback)，对超时路径释放毒素。
 * 
 * 2. 微观层：利用 ProLiS_SRS 将排序映射为 VM 分配 (Decoding)。
 *    - 创新点 C: 调用 ProLiS_SRS 的松弛预留和帕累托优化逻辑。
 */
public class LACO_PA implements Scheduler {
    // --- 参数设置 ---
    private static final double ALPHA = 1.0;        // 信息素权重
    private static final double BETA = 2.0;         // 启发式信息权重
    private static final double GAMMA = 2.0;        // [创新] 毒素(负反馈)权重
    private static final double EVAP_RATIO = 0.8;   // 挥发率
    private static final int NO_OF_ITE = 50;        // 迭代次数
    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);
    private static final int NO_OF_ANTS = 20;       // 蚂蚁数量
    
    private double[][] pheromone; 
    private double[][] toxin;       // [创新] 毒素矩阵
    private double[] heuristic;     // [创新] 物理感知启发式信息
    
    private Workflow wf;
    
    // [关键修改] 这里使用 ProLiS_SRS 作为底层解码器
    private ProLiS_SRS pds = new ProLiS_SRS(1.5); 
    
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
                toxin[i][j] = 1.0;      // 初始毒素为 1.0 (无惩罚)
            }
        }

        // 2. 初始化物理感知启发式信息
        // 使用 ProLiS_SRS 的 theta 参数计算基础 Rank
        wf.calcPURank(pds.getTheta()); 
        initPhysicsAwareHeuristic();

        // 计算基准 Makespan (用于动态截止期缩放)
        Benchmarks bench = new Benchmarks(wf);
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        
        Ant gbAnt = null;   // 全局最优蚂蚁
        
        // 迭代搜索
        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
            
            // 动态调整截止期 (Epsilon Constraint)
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() +
                    (maxMakespan - wf.getDeadline()) * Math.pow((1 - (double)iterIndex/NO_OF_EPSILON_ITE), 4);
            
            Ant lbAnt = null;   // 本轮最优蚂蚁
            
            // 3. 蚂蚁并行构建解
            for(int antId = 0; antId < NO_OF_ANTS; antId++){
                Ant ant = new Ant();
                ant.constructASolution(); // 内部会调用 ProLiS_SRS
                
                // 记录本轮最优 (仅考虑满足 epsilonDeadline 的解)
                if (ant.solution.calcMakespan() <= epsilonDeadline + 0.0001) {
                    if (lbAnt == null || ant.solution.calcCost() < lbAnt.solution.calcCost()) {
                        lbAnt = ant;
                    }
                }
                
                // [创新] 负反馈：如果解严重超时，释放毒素
                if (ant.solution.calcMakespan() > wf.getDeadline()) {
                    ant.releaseToxin();
                }
            }
            
            // 4. 更新信息素 (正反馈)
            // 挥发
            for(int j = 0; j < size; j++)   
                for(int i = 0; i < size; i++)
                    pheromone[j][i] *= EVAP_RATIO;
            
            // 增强：混合策略 (Global Best + Local Best)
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
                    System.out.printf("Iter %d: Cost=%.2f, Time=%.2f (Updated)\n", 
                            iterIndex, gbAnt.getSolution().calcCost(), gbAnt.getSolution().calcMakespan());
                }
            }
        }
        
        return (gbAnt != null) ? gbAnt.getSolution() : null;
    }
    
    /**
     * [创新实现] 物理感知启发式初始化
     * 结合 pURank 和 CCR (通信计算比)
     */
    private void initPhysicsAwareHeuristic() {
        double maxSpeed = VM.SPEEDS[VM.FASTEST];
        
        for(Task t : wf) {
            double pURank = t.getpURank();
            
            // 计算 CCR (总出边数据量 / 平均计算量)
            double totalTransfer = 0;
            for(Edge e : t.getOutEdges()) {
                totalTransfer += e.getDataSize();
            }
            double avgExec = t.getTaskSize() / (maxSpeed / 2.0); 
            
            double ccr = (avgExec > 0) ? (totalTransfer / VM.NETWORK_SPEED) / avgExec : 0;
            
            // 刚性因子：CCR 越大，该任务越难被压缩，越需要优先调度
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
            List<Task> S = new ArrayList<Task>(); // Ready tasks (入度为0)
            S.add(wf.get(0));       

            for(Task t : wf) t.setTopoCount(0);
            
            int tIndex = 0;
            while(S.size() > 0){
                Task task;       
                if(tIndex == 0)   
                    task = S.remove(0); // Entry task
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

            // [关键] 调用 ProLiS_SRS 进行 VM 分配
            // 这里利用了 ProLiS_SRS 的松弛预留和帕累托优化能力
            solution = pds.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        /**
         * [创新] 引入毒素的概率选择
         * P = (tau^alpha * eta^beta) / (toxin^gamma)
         */
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            double[] probs = new double[S.size()];
            double sum = 0;     
            
            for (int i = 0; i < S.size(); i++) {
                Task t = S.get(i);
                double tau = pheromone[curTaskId][t.getId()]; // 正反馈
                double eta = heuristic[t.getId()];            // 物理感知启发式
                double tox = toxin[curTaskId][t.getId()];     // 负反馈 (排斥力)
                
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
        
        // 正反馈：成本越低，信息素越多
        public void releasePheromone() {
            // 归一化处理: 假设基准 Cost 为 100，防止数值过小
            double value = 100.0 / (solution.calcCost() + 1.0); 
            
            for(int i = 0; i < taskIdList.length - 1; i++)
                pheromone[taskIdList[i]][taskIdList[i+1]] += value * 0.1; 
        }
        
        // [创新] 负反馈：严重超时释放毒素
        public void releaseToxin() {
            double makespan = solution.calcMakespan();
            double deadline = wf.getDeadline();
            
            double violationRatio = (makespan - deadline) / deadline;
            if (violationRatio < 0) violationRatio = 0;
            
            // 毒素强度与违约程度成正比
            double poison = 1.0 + violationRatio; 
            
            for(int i = 0; i < taskIdList.length - 1; i++) {
                toxin[taskIdList[i]][taskIdList[i+1]] += poison * 0.1;
                // 限制上限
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