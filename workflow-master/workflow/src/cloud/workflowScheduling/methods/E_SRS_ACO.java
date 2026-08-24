package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;

import cloud.workflowScheduling.setting.*;

/**
 * E-SRS-ACO: Entropy-driven Adaptive Ant Colony Optimization with Slack Removal Strategy
 * * 改进点 1 (SRS): 使用 ProLiS_SRS 进行基于去虚假松弛的 Deadline 分配和 VM 选择。
 * 改进点 2 (Entropy): 利用费洛蒙矩阵的信息熵动态调整 rho (挥发率) 和 q0 (贪婪因子)。
 */
public class E_SRS_ACO implements Scheduler {
    
    // 基础 ACO 参数
    private static final double ALPHA = 1.0;
    private static final double BETA = 2.0;
    private static final int NO_OF_ITE = 100; // 迭代次数
    private static final int NO_OF_ANTS = 20; // 蚂蚁数量
    
    // 自适应参数初始值
    private double currentRho = 0.1;  // 动态挥发率 (Initial Global Evaporation Rate)
    private double currentQ0 = 0.7;   // 动态贪婪因子 (Initial Exploration Threshold)
    
    // 熵阈值控制 (将在初始化时根据任务规模设定)
    private double minEntropyThreshold;
    private double maxEntropyThreshold;

    private double[][] pheromone; 
    private double[] heuristic;
    private Workflow wf;
    
    // 引入 SRS 策略的核心对象
    private ProLiS_SRS srsStrategy; 
    
    private double epsilonDeadline;

    public E_SRS_ACO() {
        // 使用默认 theta 初始化 SRS 策略
        this.srsStrategy = new ProLiS_SRS(1.5);
    }

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        int size = wf.size();
        
        // 1. 初始化
        heuristic = new double[size];
        pheromone = new double[size][size];
        // 初始化费洛蒙
        for(int i = 0; i < size; i++)
            for(int j = 0; j < size; j++)
                pheromone[i][j] = 1.0;

        // 根据任务规模设定熵的阈值
        // 最大可能的熵是 log(size)，我们设定相对比例
        double maxPossibleEntropy = Math.log(size); 
        minEntropyThreshold = 0.3 * maxPossibleEntropy; // 停滞警戒线
        maxEntropyThreshold = 0.8 * maxPossibleEntropy; // 混乱警戒线

        // 计算基准 Deadline (同 LACO)
        Benchmarks bench = new Benchmarks(wf);
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);

        Ant gbAnt = null; // Global Best Ant

        // ================= 迭代主循环 =================
        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
            
            // 2. 准备启发式信息 (每次迭代可能会变，如果结合了动态 heuristic)
            // 这里保持使用 pURank，但可以结合 SRS 的逻辑进行微调，这里暂沿用 LACO 的设定
            wf.calcPURank(srsStrategy.getTheta());
            for(Task t : wf)
                heuristic[t.getId()] = t.getpURank();
            
            // 动态 Deadline 缩进
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() + 
                    (maxMakespan - wf.getDeadline()) * Math.pow((1 - (double)iterIndex/NO_OF_EPSILON_ITE), 4);

            Ant lbAnt = null; // Local Best Ant for this iteration
            Ant[] ants = new Ant[NO_OF_ANTS];

            // 3. 蚂蚁构建解
            for(int antId = 0; antId < NO_OF_ANTS; antId++){
                ants[antId] = new Ant();
                ants[antId].constructASolution();
                
                // 更新迭代最优 (Local Best)
                if(lbAnt == null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline))
                    lbAnt = ants[antId];
            }
            
            // 更新全局最优 (Global Best)
            if(gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
                gbAnt = lbAnt;
            }

            // 4. 计算当前费洛蒙矩阵的熵 (Entropy Calculation)
            double currentEntropy = calcAverageEntropy();
            
            // 5. 自适应调整参数 (Adaptive Mechanism)
            adaptParameters(currentEntropy);
            
            // 6. 费洛蒙更新 (使用动态 rho)
            // 挥发
            for(int j = 0; j < size; j++)   
                for(int i = 0; i < size; i++)
                    pheromone[j][i] *= (1.0 - currentRho);
            
            // 增强 (Global Best Update)
            if(gbAnt != null) {
                gbAnt.releasePheromone();
            }

            // 限制费洛蒙范围，防止停滞
            for(int j = 0; j < size; j++){
                for(int i = 0; i < size; i++){
                    if(pheromone[j][i] > 1.0) pheromone[j][i] = 1.0;
                    else if(pheromone[j][i] < 0.2) pheromone[j][i] = 0.2;
                }
            }
            
            // 日志输出
            if (iterIndex % 10 == 0) {
                System.out.printf("Iter: %3d | Cost: %5.2f | Time: %5.2f | Entropy: %5.2f | rho: %.2f | q0: %.2f\n", 
                        iterIndex, 
                        gbAnt.getSolution().calcCost(), 
                        gbAnt.getSolution().calcMakespan(),
                        currentEntropy, currentRho, currentQ0);
            }
        }
        
        return gbAnt.getSolution();
    }

    /**
     * 计算费洛蒙矩阵的平均信息熵
     * H = - sum(p * log(p))
     */
    private double calcAverageEntropy() {
        double totalEntropy = 0;
        int n = wf.size();
        
        for (int i = 0; i < n; i++) {
            double rowSum = 0;
            // 计算归一化分母
            for (int j = 0; j < n; j++) {
                rowSum += pheromone[i][j];
            }
            
            if (rowSum == 0) continue;

            double rowEntropy = 0;
            for (int j = 0; j < n; j++) {
                double p = pheromone[i][j] / rowSum;
                if (p > 0) {
                    rowEntropy += -1 * p * Math.log(p);
                }
            }
            totalEntropy += rowEntropy;
        }
        return totalEntropy / n;
    }

    /**
     * 基于熵值的自适应参数调整
     */
    private void adaptParameters(double entropy) {
        // Case A: 熵过低 (停滞) -> 增加挥发率，强迫遗忘旧路径，促进探索
        if (entropy < minEntropyThreshold) {
            currentRho = Math.min(0.5, currentRho + 0.05); // 上限 0.5
            currentQ0  = Math.max(0.2, currentQ0 - 0.1);   // 降低贪婪度，增加随机性
        } 
        // Case B: 熵过高 (盲目) -> 增加贪婪因子 q0，利用现有信息收敛
        else if (entropy > maxEntropyThreshold) {
            currentRho = Math.max(0.1, currentRho - 0.05); // 恢复正常挥发
            currentQ0  = Math.min(0.9, currentQ0 + 0.1);   // 高度贪婪
        } 
        // Case C: 正常区间 -> 缓慢恢复默认值
        else {
            currentRho = 0.1; 
            currentQ0  = 0.7;
        }
    }

    // ================== 内部类 Ant ==================
    private class Ant {
        private Solution solution;
        private int[] taskIdList = new int[wf.size()]; // 存储任务排序
        
        public Solution constructASolution(){
            List<Task> L = new ArrayList<Task>();
            List<Task> S = new ArrayList<Task>(); // 可用任务集合 (入度为0)
            S.add(wf.get(0));       

            // 重置拓扑计数
            for(Task t : wf) t.setTopoCount(0);
            
            int tIndex = 0;
            while(S.size() > 0){
                Task task;       
                if(tIndex == 0)   
                    task = S.remove(0); // entry task
                else
                    // 使用带 q0 的伪随机比例规则选择下一个任务
                    task = chooseNextTask(taskIdList[tIndex], S);
                
                taskIdList[tIndex] = task.getId();
                tIndex++;
                L.add(task);                    
                
                // 更新后继节点的依赖计数
                for(Edge e : task.getOutEdges()){   
                    Task child = e.getDestination();
                    child.setTopoCount(child.getTopoCount() + 1);
                    if(child.getTopoCount() == child.getInEdges().size())   
                        S.add(child);               
                }
            }

            // ★关键修改★: 使用 SRS 策略 (ProLiS_SRS) 来将任务列表映射到虚拟机
            // 这里调用的是 ProLiS_SRS 中的 buildViaTaskList，它包含了去除虚假松弛的逻辑
            solution = srsStrategy.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        // 改进的选择策略：伪随机比例规则 (Pseudo-Random Proportional Rule)
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            // 1. 贪婪选择 (Exploitation)
            // 如果随机数 < q0，直接选择 (pheromone * heuristic) 最大的那个
            if (random() < currentQ0) {
                Task bestTask = null;
                double maxVal = -1.0;
                
                for (Task t : S) {
                    double val = pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
                    if (val > maxVal) {
                        maxVal = val;
                        bestTask = t;
                    }
                }
                if(bestTask != null) {
                    S.remove(bestTask);
                    return bestTask;
                }
            }
            
            // 2. 轮盘赌选择 (Exploration) - 同原 LACO 逻辑
            double sum = 0;     
            for (Task t : S)    
                sum += pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
            
            double slice = sum * random();
            double k = 0;           
            int chosenIndex = 0;
            for (int indexInS = 0; indexInS < S.size(); indexInS++) { 
                Task t = S.get(indexInS);
                k += pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
                if (k >= slice) {
                    chosenIndex = indexInS;
                    break;
                }
            }
            return S.remove(chosenIndex);
        }
        
        public void releasePheromone() {
            // 费洛蒙增量公式 (可根据实验效果调整，这里保持与 LACO 一致或引入 Cost 敏感)
            double value = 1.0 / solution.calcCost() + 0.5; 
            for(int i = 0; i < taskIdList.length - 1; i++)
                pheromone[taskIdList[i]][taskIdList[i+1]] += value;
        }

        public Solution getSolution() {
            return solution;
        }
    }
}