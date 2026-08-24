package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;

import cloud.workflowScheduling.setting.*;

/**
 * Improved LACO: Physics-Aware Ant Colony Optimization
 * 创新点：引入基于 CCR (通信计算比) 的物理感知启发式策略
 */
public class LACO2 implements Scheduler {
    // 参数设置
    private static final double ALPHA = 1.0;        // 信息素重要度
    private static final double BETA = 2.0;         // 启发式信息重要度
    private static final double EVAP_RATIO = 0.8;   // 信息素挥发率 (保留 0.8)
    private static final int NO_OF_ITE = 50;        // 迭代次数
    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);
    private static final int NO_OF_ANTS = 20;       // 种群大小
    
    private double[][] pheromone; 
    private double[] heuristic;
    private Workflow wf;
    
    // 底层解码器：建议使用之前提供的【改进版 ProLiS】以获得最佳效果
    private ProLiS2 pds = new ProLiS2(1.5);
    
    private double epsilonDeadline;
    
    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        int size = wf.size();
        
        // 1. 初始化启发式信息 (核心改进处)
        heuristic = new double[size];
        initPhysicsAwareHeuristic(); 
        
        // 2. 初始化信息素
        pheromone = new double[size][size];
        for(int i = 0; i < size; i++)
            for(int j = 0; j < size; j++)
                pheromone[i][j] = 1.0; // 初始浓度

        // 3. 计算截止期基准
        Benchmarks bench = new Benchmarks(wf);
        // 获取最宽松的时间作为初始 epsilon
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        
        Ant gbAnt = null; // Global Best Ant
        
        // 4. 开始迭代
        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
            
            // 动态调整截止期：前期宽松(利于探索)，后期收紧(利于收敛)
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() +
                    (maxMakespan - wf.getDeadline()) * Math.pow((1 - (double)iterIndex/NO_OF_EPSILON_ITE), 4);
            
            Ant lbAnt = null; // Local Best Ant (本轮最优)
            Ant[] ants = new Ant[NO_OF_ANTS];
            
            // 蚂蚁并行构建解
            for(int antId = 0; antId < NO_OF_ANTS; antId++){
                ants[antId] = new Ant();
                ants[antId].constructASolution();
                
                // 更新本轮最优
                if(lbAnt == null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline)) {
                    lbAnt = ants[antId];
                }
            }
            
            // 信息素挥发
            for(int j = 0; j < size; j++)
                for(int i = 0; i < size; i++)
                    pheromone[j][i] *= EVAP_RATIO;
            
            // 信息素更新 (混合策略：全局最优 + 局部最优)
            // 90% 概率加强全局最优 (Exploitation)，10% 概率加强本轮最优 (Exploration)
            if(gbAnt != null && random() > 0.1) {
                gbAnt.releasePheromone();
            } else {
                lbAnt.releasePheromone();
            }
            
            // 信息素限制 (防止停滞)
            for(int j = 0; j < size; j++){
                for(int i = 0; i < size; i++){
                    if(pheromone[j][i] > 1.0) pheromone[j][i] = 1.0;
                    else if(pheromone[j][i] < 0.2) pheromone[j][i] = 0.2;
                }
            }
            
            // 更新全局最优
            if(gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
                gbAnt = lbAnt;
                System.out.printf("Iteration %3d: Cost=%.2f, Time=%.2f, Deadline=%.2f\n", 
                        iterIndex,
                        gbAnt.getSolution().calcCost(),
                        gbAnt.getSolution().calcMakespan(),
                        epsilonDeadline);
            }
        }
        return gbAnt.getSolution();
    }
    
    /**
     * [核心创新点] 初始化物理感知启发式信息
     * 不仅考虑 pURank (关键路径距离)，还引入 CCR (资源刚性)
     */
    private void initPhysicsAwareHeuristic() {
        // 先计算基础的 pURank
        wf.calcPURank(pds.getTheta());
        
        for(Task t : wf) {
            double baseRank = t.getpURank();
            
            // 计算任务的刚性 (Rigidity)
            // Rigidity ~ I/O Data Size / Computation Size
            double totalOutputData = 0;
            for(Edge e : t.getOutEdges()) {
                totalOutputData += e.getDataSize();
            }
            
            // 防止除以0
            double compSize = t.getTaskSize() > 0 ? t.getTaskSize() : 0.001;
            
            // CCR (Communication-to-Computation Ratio)
            // 这里的系数 0.5 是权重调节，表示我们对 I/O 的重视程度
            double rigidityFactor = 1.0 + 0.5 * (totalOutputData / compSize);
            
            // 使用 Log 对数平滑，防止个别传输巨大的任务主导整个搜索
            // heuristic = pURank * log(Rigidity)
            // 对于 Montage，rigidityFactor 很大，heuristic 会显著增加
            // 对于 Cybershake，rigidityFactor 接近 1，heuristic 保持原样
            heuristic[t.getId()] = baseRank * Math.log10(10.0 * rigidityFactor);
        }
    }
    
    // ----------------- 内部类：蚂蚁 -----------------
    private class Ant {
        private Solution solution;
        private int[] taskIdList = new int[wf.size()]; // 记录蚂蚁走过的路径(任务顺序)
        
        public Ant(){
            // 构造函数
        }
        
        public Solution constructASolution(){
            List<Task> L = new ArrayList<Task>();   // 最终生成的拓扑序列
            List<Task> S = new ArrayList<Task>();   // 可选任务集合 (入度为0的任务)
            
            // 初始化 S
            S.add(wf.get(0));       
            for(Task t : wf) t.setTopoCount(0); // 重置拓扑计数器
            
            int tIndex = 0;
            while(S.size() > 0){
                Task task;       
                // 选择下一个任务
                if(tIndex == 0) 
                    task = S.remove(0); // 必须先选 entry
                else
                    task = chooseNextTask(taskIdList[tIndex-1], S); // 概率选择
                
                taskIdList[tIndex] = task.getId(); // 记录路径
                tIndex++;
                L.add(task);
                
                // 更新后续任务的入度
                for(Edge e : task.getOutEdges()){
                    Task child = e.getDestination();
                    child.setTopoCount(child.getTopoCount() + 1);
                    // 如果所有父节点都已调度，加入可选集合 S
                    if(child.getTopoCount() == child.getInEdges().size())
                        S.add(child);                   
                }
            }

            // [关键] 使用 ProLiS 将顺序映射为具体调度
            // 这里的 pds 应该是你修改过的 Improved ProLiS
            solution = pds.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        /**
         * 轮盘赌选择下一个任务
         * P_ij = (pheromone_ij ^ alpha) * (heuristic_j ^ beta)
         */
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            double[] probs = new double[S.size()];
            double sum = 0;     
            
            // 1. 计算所有可选任务的概率分子
            for (int i = 0; i < S.size(); i++) {
                Task t = S.get(i);
                // 信息素：从当前任务跳转到 t 的历史经验
                double tau = pheromone[curTaskId][t.getId()];
                // 启发式：t 自身的物理属性 (Rank + Rigidity)
                double eta = heuristic[t.getId()];
                
                double p = Math.pow(tau, ALPHA) * Math.pow(eta, BETA);
                probs[i] = p;
                sum += p;
            }
            
            // 2. 轮盘赌选择
            double slice = sum * random();
            double k = 0;           
            for (int i = 0; i < S.size(); i++) { 
                k += probs[i];
                if (k >= slice) {
                    return S.remove(i);
                }
            }
            // 兜底（理论上不应执行到这里）
            return S.remove(S.size() - 1);
        }
        
        // 释放信息素：成本越低，释放越多
        public void releasePheromone() {
            // 适应度函数：这里的常数 1.0 可以根据实际 Cost 量级调整，保证 pheromone 在合理范围
            // 如果 Cost 很大 (e.g. 1000)，value 就会很小。这没关系，主要是相对大小。
            double value = 1.0 / (solution.calcCost() + 0.00001); 
            
            // 增强路径上的信息素
            for(int i = 0; i < taskIdList.length - 1; i++) {
                int u = taskIdList[i];
                int v = taskIdList[i+1];
                // 累加式更新
                pheromone[u][v] += value;
            }
        }

        public Solution getSolution() {
            return solution;
        }
    }
}