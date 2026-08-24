//////package cloud.workflowScheduling.methods;
//////
//////import static java.lang.Math.*;
//////import java.util.*;
//////
//////import cloud.workflowScheduling.setting.*;
//////
//////public class LACO6 implements Scheduler {
//////    private static final double ALPHA = 1;
//////    private static final double BETA = 2;
//////    private static final double EVAP_RATIO = 0.8;
//////    private static final int NO_OF_ITE = 50;
//////    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE*0.7);
//////    private static final int NO_OF_ANTS = 20;
//////    
//////    private double[][] pheromone; 
//////    private double[] heuristic;
//////    private Workflow wf;
//////    
//////    private ProLiS6 pds = new ProLiS6(1.5);
//////    
//////    private double epsilonDeadline;
//////    
//////    @Override
//////    public Solution schedule(Workflow wf) {
//////        this.wf = wf;
//////        
//////        // 【新增】自适应计算刚性因子 (Adaptive Rigidity)
//////        // 在调度开始前，分析工作流特性 (CCR)
//////        double ccr = calcCCR(wf);
//////        double adaptiveRigidity = 0.8; // 默认值
//////        
//////        if (ccr >= 1.0) {
//////            adaptiveRigidity = 1.0; // 数据密集型 (CyberShake): 全力扣除松弛
//////        } else if (ccr <= 0.5) {
//////            adaptiveRigidity = 0.5; // 计算密集型 (Genome/Sipht): 柔性扣除，防止过紧
//////        } else {
//////            adaptiveRigidity = 0.8; // 混合型 (Ligo/Montage)
//////        }
//////        
//////        // 将因子传递给 ProLiS6
//////        pds.setRigidityFactor(adaptiveRigidity);
//////        
//////        // System.out.println("Workflow CCR: " + ccr + ", Applied Rigidity Factor: " + adaptiveRigidity);
//////
//////        int size = wf.size();
//////        heuristic = new double[size];
//////        pheromone = new double[size][size];
//////        for(int i =0;i<size;i++)        
//////            for(int j=0;j<size;j++)
//////                pheromone[i][j] = 1;
//////
//////        Benchmarks bench = new Benchmarks(wf);
//////        double maxMakespan = bench.getCheapSchedule().calcMakespan();
//////        Ant gbAnt = null;   
//////        
//////        // 初始反馈为空
//////        pds.setFeedbackEdges(new HashSet<Edge>());
//////
//////        for(int iterIndex = 0; iterIndex<NO_OF_ITE; iterIndex++){    
//////            Ant[] ants = new Ant[NO_OF_ANTS];
//////            for(Task t : wf)    
//////                heuristic[t.getId()] = t.getpURank();
//////            
//////            if(maxMakespan<wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
//////                epsilonDeadline = wf.getDeadline();
//////            else
//////                epsilonDeadline = wf.getDeadline() +
//////                    (maxMakespan-wf.getDeadline())* Math.pow((1-(double)iterIndex/NO_OF_EPSILON_ITE), 4);
//////            
//////            Ant lbAnt = null;   
//////            for(int antId = 0;antId<NO_OF_ANTS;antId++){
//////                ants[antId] = new Ant();
//////                ants[antId].constructASolution();
//////                if(lbAnt==null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline))
//////                    lbAnt = ants[antId];
//////            }
//////            
//////            for(int j =0;j<size;j++)    
//////                for(int i=0;i<size;i++)
//////                    pheromone[j][i] *= EVAP_RATIO;
//////            
//////            if(gbAnt!=null && random()>0.9)
//////                gbAnt.releasePheromone();
//////            else
//////                lbAnt.releasePheromone();
//////                
//////            for(int j =0;j<size;j++){
//////                for(int i=0;i<size;i++){
//////                    if(pheromone[j][i]>1)
//////                        pheromone[j][i]=1;
//////                    else if(pheromone[j][i]<0.2)
//////                        pheromone[j][i]=0.2;
//////                }
//////            }
//////            
//////            if(gbAnt==null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
//////                gbAnt = lbAnt;
//////                System.out.printf("Iteration index：%3d\t%5.2f\t%5.2f\t%5.2f\n",iterIndex,
//////                        gbAnt.getSolution().calcCost(),
//////                        gbAnt.getSolution().calcMakespan(),epsilonDeadline);
//////            }
//////            
//////            // 反馈机制：提取传输时间为 0 的边
//////            if (gbAnt != null) {
//////                Set<Edge> zeroEdges = extractZeroCostEdges(gbAnt.getSolution());
//////                pds.setFeedbackEdges(zeroEdges);
//////            }
//////        }
//////        return gbAnt.getSolution();
//////    }
//////    
//////    // 【新增】辅助方法：计算通信计算比 (CCR)
//////    private double calcCCR(Workflow wf) {
//////        double totalDataSize = 0;
//////        double totalTaskSize = 0;
//////        int edgeCount = 0;
//////        int taskCount = 0;
//////
//////        for (Task t : wf) {
//////            // 忽略 entry 和 exit 节点的计算量（通常为0）
//////            if (!t.getName().equalsIgnoreCase("entry") && !t.getName().equalsIgnoreCase("exit")) {
//////                totalTaskSize += t.getTaskSize();
//////                taskCount++;
//////            }
//////            for (Edge e : t.getOutEdges()) {
//////                totalDataSize += e.getDataSize();
//////                edgeCount++;
//////            }
//////        }
//////        
//////        if (taskCount == 0) return 0;
//////
//////        // 平均计算时间 (假设平均速度)
//////        double avgSpeed = 0;
//////        for (double s : VM.SPEEDS) avgSpeed += s;
//////        avgSpeed /= VM.SPEEDS.length;
//////        double avgCompTime = (totalTaskSize / taskCount) / avgSpeed;
//////
//////        // 平均通信时间
//////        double avgCommTime = 0;
//////        if (edgeCount > 0) {
//////            avgCommTime = (totalDataSize / edgeCount) / VM.NETWORK_SPEED;
//////        }
//////
//////        if (avgCompTime == 0) return 0;
//////        return avgCommTime / avgCompTime;
//////    }
//////    
//////    private Set<Edge> extractZeroCostEdges(Solution sol) {
//////        Set<Edge> edges = new HashSet<>();
//////        Map<Task, Allocation> mapping = sol.getRevMapping();
//////        
//////        for (Task task : wf) {
//////            Allocation dstAlloc = mapping.get(task);
//////            if (dstAlloc == null) continue;
//////            
//////            for (Edge e : task.getInEdges()) {
//////                Task parent = e.getSource();
//////                Allocation srcAlloc = mapping.get(parent);
//////                
//////                if (srcAlloc != null && srcAlloc.getVM() == dstAlloc.getVM()) {
//////                    edges.add(e);
//////                }
//////            }
//////        }
//////        return edges;
//////    }
//////    
//////    private class Ant {
//////        private Solution solution;
//////        private int[] taskIdList = new int[wf.size()];
//////        
//////        public Ant(){
//////            wf.calcPURank(pds.getTheta());
//////        }
//////        
//////        public Solution constructASolution(){
//////            List<Task> L = new ArrayList<Task>();   
//////            List<Task> S = new ArrayList<Task>();   
//////            S.add(wf.get(0));       
//////
//////            for(Task t : wf)        
//////                t.setTopoCount(0);
//////            
//////            int tIndex = 0;         
//////            while(S.size()>0){
//////                Task task;       
//////                if(tIndex==0) { 
//////                    task = S.remove(0); 
//////                } else {
//////                    task = chooseNextTask(taskIdList[tIndex-1], S);
//////                }
//////                
//////                taskIdList[tIndex] = task.getId();
//////                tIndex++;
//////                L.add(task);                    
//////                
//////                for(Edge e : task.getOutEdges()){   
//////                    Task child = e.getDestination();
//////                    child.setTopoCount(child.getTopoCount()+1);
//////                    if(child.getTopoCount() == child.getInEdges().size())   
//////                        S.add(child);               
//////                }
//////            }
//////
//////            solution =  pds.buildViaTaskList(wf, L, epsilonDeadline);
//////            return solution;
//////        }
//////        
//////        private Task chooseNextTask(int curTaskId, List<Task> S) {
//////            double sum = 0;     
//////            for (Task t : S)    
//////                sum += pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
//////            
//////            double slice = sum * random();
//////            double k = 0;           
//////            int chosenIndex = 0;            
//////            for (int indexInS = 0; indexInS < S.size(); indexInS++) { 
//////                Task t = S.get(indexInS);
//////                double prob = pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
//////                k += prob;
//////                if (k >= slice) {
//////                    chosenIndex = indexInS;
//////                    break;
//////                }
//////            }
//////            if(chosenIndex >= S.size()) chosenIndex = S.size() - 1;
//////            
//////            return S.remove(chosenIndex);
//////        }
//////        
//////        public void releasePheromone() {
//////            double value = 1 / solution.calcCost() + 0.5;
//////            for(int i = 0;i<taskIdList.length-1; i++)
//////                pheromone[taskIdList[i]][taskIdList[i+1]] += value;
//////        }
//////
//////        public Solution getSolution() {
//////            return solution;
//////        }
//////    }
//////}
////
//package cloud.workflowScheduling.methods;
//
//import static java.lang.Math.*;
//import java.util.*;
//
//import cloud.workflowScheduling.setting.*;
//
//public class LACO6 implements Scheduler {
//    private static final double ALPHA = 1;
//    private static final double BETA = 2;
//    private static final double EVAP_RATIO = 0.8;
//    private static final int NO_OF_ITE = 50;
//    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE*0.7);
//    private static final int NO_OF_ANTS = 20;
//    
// // 协同因子：亲和度对序列权重的放大倍数
// // 建议设为 1.0 ~ 3.0，值越大，蚂蚁越倾向于把“亲密”的任务连在一起
// private static final double SYNERGY_FACTOR = 2.0;
//    
//    // --- [新增] 资源亲和度信息素参数 ---
//    private double[][] vmPheromone; 
//    private static final double VM_PHEROMONE_INIT = 1.0;
//    private static final double VM_RHO = 0.5; // 挥发率
//    
//    private double[][] pheromone; // 原有的序列信息素
//    private double[] heuristic;
//    private Workflow wf;
//    
//    private ProLiS6 pds = new ProLiS6(1.5);
//    
//    private double epsilonDeadline;
//    
//    @Override
//    public Solution schedule(Workflow wf) {
//        this.wf = wf;
//        
//        // 1. 自适应刚性因子设定 (CCR Check)
//        double ccr = calcCCR(wf);
//        double adaptiveRigidity = 0.8;
//        if (ccr >= 1.0) adaptiveRigidity = 1.0;
//        else if (ccr <= 0.5) adaptiveRigidity = 0.5;
//        pds.setRigidityFactor(adaptiveRigidity);
//        
//        int size = wf.size();
//        heuristic = new double[size];
//        pheromone = new double[size][size];
//        
//        // 2. 初始化两类信息素
//        vmPheromone = new double[size][size];
//        for(int i =0;i<size;i++) {
//            for(int j=0;j<size;j++) {
//                pheromone[i][j] = 1;
//                vmPheromone[i][j] = VM_PHEROMONE_INIT; // 初始化亲和度
//            }
//        }
//
//        Benchmarks bench = new Benchmarks(wf);
//        double maxMakespan = bench.getCheapSchedule().calcMakespan();
//        Ant gbAnt = null;   
//        
//        pds.setFeedbackEdges(new HashSet<Edge>());
//
//        for(int iterIndex = 0; iterIndex<NO_OF_ITE; iterIndex++){    
//            
//            // 3. 将当前的亲和度信息素传给 ProLiS6，供本轮调度使用
//            pds.setVMPheromone(vmPheromone);
//            
//            Ant[] ants = new Ant[NO_OF_ANTS];
//            for(Task t : wf)    
//                heuristic[t.getId()] = t.getpURank();
//            
//            if(maxMakespan<wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
//                epsilonDeadline = wf.getDeadline();
//            else
//                epsilonDeadline = wf.getDeadline() +
//                    (maxMakespan-wf.getDeadline())* Math.pow((1-(double)iterIndex/NO_OF_EPSILON_ITE), 4);
//            
//            Ant lbAnt = null;   
//            for(int antId = 0;antId<NO_OF_ANTS;antId++){
//                ants[antId] = new Ant();
//                ants[antId].constructASolution();
//                if(lbAnt==null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline))
//                    lbAnt = ants[antId];
//            }
//            
//            // 更新序列信息素 (Standard ACO)
//            for(int j =0;j<size;j++)    
//                for(int i=0;i<size;i++)
//                    pheromone[j][i] *= EVAP_RATIO;
//            
//            if(gbAnt!=null && random()>0.9)
//                gbAnt.releasePheromone();
//            else
//                lbAnt.releasePheromone();
//                
//            for(int j =0;j<size;j++){
//                for(int i=0;i<size;i++){
//                    if(pheromone[j][i]>1) pheromone[j][i]=1;
//                    else if(pheromone[j][i]<0.2) pheromone[j][i]=0.2;
//                }
//            }
//            
//            if(gbAnt==null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
//                gbAnt = lbAnt;
//                System.out.printf("Iteration index：%3d\t%5.2f\t%5.2f\t%5.2f\n",iterIndex,
//                        gbAnt.getSolution().calcCost(),
//                        gbAnt.getSolution().calcMakespan(),epsilonDeadline);
//            }
//            
//            // 4. 更新反馈信息 (零代价边)
//            if (gbAnt != null) {
//                Set<Edge> zeroEdges = extractZeroCostEdges(gbAnt.getSolution());
//                pds.setFeedbackEdges(zeroEdges);
//                
//                // 5. 更新亲和度信息素 (基于 Global Best)
//                updateVMPheromone(gbAnt.getSolution(), size);
//            }
//        }
//        return gbAnt.getSolution();
//    }
//    
//    // --- 新增：更新亲和度信息素 ---
//    private void updateVMPheromone(Solution bestSol, int size) {
//        // 挥发
//        for(int i=0; i<size; i++)
//            for(int j=0; j<size; j++)
//                vmPheromone[i][j] *= (1.0 - VM_RHO);
//
//        // 增强：遍历最优解，找出“父子同VM”的边，增加信息素
//        Map<Task, Allocation> mapping = bestSol.getRevMapping();
//        for (Task child : wf) {
//            Allocation childAlloc = mapping.get(child);
//            if(childAlloc == null) continue;
//            
//            for(Edge e : child.getInEdges()) {
//                Task parent = e.getSource();
//                Allocation parentAlloc = mapping.get(parent);
//                
//                if(parentAlloc != null && parentAlloc.getVM() == childAlloc.getVM()) {
//                    int u = parent.getId();
//                    int v = child.getId();
//                    vmPheromone[u][v] += 1.0; // 奖励强度
//                }
//            }
//        }
//    }
//    
//    private double calcCCR(Workflow wf) {
//        double totalDataSize = 0;
//        double totalTaskSize = 0;
//        int edgeCount = 0;
//        int taskCount = 0;
//
//        for (Task t : wf) {
//            if (!t.getName().equalsIgnoreCase("entry") && !t.getName().equalsIgnoreCase("exit")) {
//                totalTaskSize += t.getTaskSize();
//                taskCount++;
//            }
//            for (Edge e : t.getOutEdges()) {
//                totalDataSize += e.getDataSize();
//                edgeCount++;
//            }
//        }
//        
//        if (taskCount == 0) return 0;
//
//        double avgSpeed = 0;
//        for (double s : VM.SPEEDS) avgSpeed += s;
//        avgSpeed /= VM.SPEEDS.length;
//        double avgCompTime = (totalTaskSize / taskCount) / avgSpeed;
//
//        double avgCommTime = 0;
//        if (edgeCount > 0) {
//            avgCommTime = (totalDataSize / edgeCount) / VM.NETWORK_SPEED;
//        }
//
//        if (avgCompTime == 0) return 0;
//        return avgCommTime / avgCompTime;
//    }
//    
//    private Set<Edge> extractZeroCostEdges(Solution sol) {
//        Set<Edge> edges = new HashSet<>();
//        Map<Task, Allocation> mapping = sol.getRevMapping();
//        
//        for (Task task : wf) {
//            Allocation dstAlloc = mapping.get(task);
//            if (dstAlloc == null) continue;
//            
//            for (Edge e : task.getInEdges()) {
//                Task parent = e.getSource();
//                Allocation srcAlloc = mapping.get(parent);
//                
//                if (srcAlloc != null && srcAlloc.getVM() == dstAlloc.getVM()) {
//                    edges.add(e);
//                }
//            }
//        }
//        return edges;
//    }
//    
//    private class Ant {
//        private Solution solution;
//        private int[] taskIdList = new int[wf.size()];
//        
//        public Ant(){
//            wf.calcPURank(pds.getTheta());
//        }
//        
//        public Solution constructASolution(){
//            List<Task> L = new ArrayList<Task>();   
//            List<Task> S = new ArrayList<Task>();   
//            S.add(wf.get(0));       
//
//            for(Task t : wf)        
//                t.setTopoCount(0);
//            
//            int tIndex = 0;         
//            while(S.size()>0){
//                Task task;       
//                if(tIndex==0) { 
//                    task = S.remove(0); 
//                } else {
//                    task = chooseNextTask(taskIdList[tIndex-1], S);
//                }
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
//            solution =  pds.buildViaTaskList(wf, L, epsilonDeadline);
//            return solution;
//        }
//        
//        private Task chooseNextTask(int curTaskId, List<Task> S) {
//            double sum = 0;     
//            for (Task t : S)    
//                sum += pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
//            
//            double slice = sum * random();
//            double k = 0;           
//            int chosenIndex = 0;            
//            for (int indexInS = 0; indexInS < S.size(); indexInS++) { 
//                Task t = S.get(indexInS);
//                double prob = pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
//                k += prob;
//                if (k >= slice) {
//                    chosenIndex = indexInS;
//                    break;
//                }
//            }
//            if(chosenIndex >= S.size()) chosenIndex = S.size() - 1;
//            
//            return S.remove(chosenIndex);
//        }
//        
//        public void releasePheromone() {
//            double value = 1 / solution.calcCost() + 0.5;
//            for(int i = 0;i<taskIdList.length-1; i++)
//                pheromone[taskIdList[i]][taskIdList[i+1]] += value;
//        }
//
//        public Solution getSolution() {
//            return solution;
//        }
//    }
//}
//
//


package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;

import cloud.workflowScheduling.setting.*;

public class LACO6 implements Scheduler {
    private static final double ALPHA = 1;
    private static final double BETA = 2;
    private static final double EVAP_RATIO = 0.8;
    private static final int NO_OF_ITE = 50;
    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE*0.7);
    private static final int NO_OF_ANTS = 20;
    
    // --- [资源亲和度相关] ---
    private double[][] vmPheromone; 
    private static final double VM_PHEROMONE_INIT = 1.0;
    private static final double VM_RHO = 0.5; // 资源信息素挥发率
    
    // --- [双层协同因子] ---
    // 决定资源亲和度对序列选择的影响力 (值越大，抱团效应越强)
    private static final double SYNERGY_FACTOR = 2.0; 
    
    private double[][] pheromone; // 序列信息素
    private double[] heuristic;
    private Workflow wf;
    
    // 使用改进后的单向调度器
    private ProLiS_Asymmetric pds = new ProLiS_Asymmetric(1.5);
    
    private double epsilonDeadline;
    
    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        
        // 1. [自适应感知] 计算 CCR 并设定刚性因子
        double ccr = calcCCR(wf);
        double adaptiveRigidity = 0.8;
        if (ccr >= 1.0) adaptiveRigidity = 1.0;      // 数据密集：全额扣除
        else if (ccr <= 0.5) adaptiveRigidity = 0.5; // 计算密集：柔性扣除
        
        pds.setRigidityFactor(adaptiveRigidity);
        
        int size = wf.size();
        heuristic = new double[size];
        pheromone = new double[size][size];
        
        // 2. 初始化双层信息素
        vmPheromone = new double[size][size];
        for(int i =0;i<size;i++) {
            for(int j=0;j<size;j++) {
                pheromone[i][j] = 1;
                vmPheromone[i][j] = VM_PHEROMONE_INIT; 
            }
        }

        Benchmarks bench = new Benchmarks(wf);
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        Ant gbAnt = null;   

        for(int iterIndex = 0; iterIndex<NO_OF_ITE; iterIndex++){    
            
            // 将资源亲和度传给调度器 (用于 VM 选择时的协同打折)
            pds.setVMPheromone(vmPheromone);
            
            Ant[] ants = new Ant[NO_OF_ANTS];
            for(Task t : wf)    
                heuristic[t.getId()] = t.getpURank();
            
            // 动态截止期调整 (Epsilon Constraint)
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() +
                    (maxMakespan-wf.getDeadline())* Math.pow((1-(double)iterIndex/NO_OF_EPSILON_ITE), 4);
            
            Ant lbAnt = null;   
            for(int antId = 0;antId<NO_OF_ANTS;antId++){
                ants[antId] = new Ant();
                ants[antId].constructASolution();
                if(lbAnt==null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline))
                    lbAnt = ants[antId];
            }
            
            // 挥发序列信息素
            for(int j =0;j<size;j++)    
                for(int i=0;i<size;i++)
                    pheromone[j][i] *= EVAP_RATIO;
            
            // 3. [协同更新] 释放信息素 (Synergy Boost Logic Inside)
            if(gbAnt!=null && random()>0.9)
                gbAnt.releasePheromone(); 
            else
                lbAnt.releasePheromone();
                
            // 信息素限制
            for(int j =0;j<size;j++){
                for(int i=0;i<size;i++){
                    if(pheromone[j][i]>1) pheromone[j][i]=1;
                    else if(pheromone[j][i]<0.2) pheromone[j][i]=0.2;
                }
            }
            
            // 更新 Global Best
            if(gbAnt==null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
                gbAnt = lbAnt;
                System.out.printf("Iteration index：%3d\t%5.2f\t%5.2f\t%5.2f\n",iterIndex,
                        gbAnt.getSolution().calcCost(),
                        gbAnt.getSolution().calcMakespan(),epsilonDeadline);
            }
            
            // 4. [资源层更新] 更新亲和度信息素 (Based on Global Best)
            if (gbAnt != null) {
                updateVMPheromone(gbAnt.getSolution(), size);
            }
        }
        return gbAnt.getSolution();
    }
    
    // 更新资源亲和度 (Resource Pheromone Update)
    private void updateVMPheromone(Solution bestSol, int size) {
        // 挥发
        for(int i=0; i<size; i++)
            for(int j=0; j<size; j++)
                vmPheromone[i][j] *= (1.0 - VM_RHO);

        // 增强：遍历最优解，找出“父子同VM”的边
        Map<Task, Allocation> mapping = bestSol.getRevMapping();
        for (Task child : wf) {
            Allocation childAlloc = mapping.get(child);
            if(childAlloc == null) continue;
            
            for(Edge e : child.getInEdges()) {
                Task parent = e.getSource();
                Allocation parentAlloc = mapping.get(parent);
                
                // 只有父子真的在同一个 VM 上，才增强亲和度
                if(parentAlloc != null && parentAlloc.getVM() == childAlloc.getVM()) {
                    int u = parent.getId();
                    int v = child.getId();
                    vmPheromone[u][v] += 1.0; 
                }
            }
        }
    }
    
    private double calcCCR(Workflow wf) {
        double totalDataSize = 0;
        double totalTaskSize = 0;
        int edgeCount = 0;
        int taskCount = 0;

        for (Task t : wf) {
            if (!t.getName().equalsIgnoreCase("entry") && !t.getName().equalsIgnoreCase("exit")) {
                totalTaskSize += t.getTaskSize();
                taskCount++;
            }
            for (Edge e : t.getOutEdges()) {
                totalDataSize += e.getDataSize();
                edgeCount++;
            }
        }
        if (taskCount == 0) return 0;
        double avgSpeed = 0;
        for (double s : VM.SPEEDS) avgSpeed += s;
        avgSpeed /= VM.SPEEDS.length;
        double avgCompTime = (totalTaskSize / taskCount) / avgSpeed;
        double avgCommTime = 0;
        if (edgeCount > 0) {
            avgCommTime = (totalDataSize / edgeCount) / VM.NETWORK_SPEED;
        }
        if (avgCompTime == 0) return 0;
        return avgCommTime / avgCompTime;
    }
    
    private class Ant {
        private Solution solution;
        private int[] taskIdList = new int[wf.size()];
        
        public Ant(){
            // 使用 pds 里的 theta
            wf.calcPURank(pds.getTheta());
        }
        
        public Solution constructASolution(){
            List<Task> L = new ArrayList<Task>();   
            List<Task> S = new ArrayList<Task>();   
            S.add(wf.get(0));       

            for(Task t : wf)        
                t.setTopoCount(0);
            
            int tIndex = 0;         
            while(S.size()>0){
                Task task;       
                if(tIndex==0) { 
                    task = S.remove(0); 
                } else {
                    task = chooseNextTask(taskIdList[tIndex-1], S);
                }
                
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

            // 调用改进后的调度器 ProLiS_Asymmetric
            solution = pds.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            double sum = 0;     
            for (Task t : S)    
                sum += pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
            
            double slice = sum * random();
            double k = 0;           
            int chosenIndex = 0;            
            for (int indexInS = 0; indexInS < S.size(); indexInS++) { 
                Task t = S.get(indexInS);
                double prob = pow(pheromone[curTaskId][t.getId()], ALPHA) * pow(heuristic[t.getId()], BETA);
                k += prob;
                if (k >= slice) {
                    chosenIndex = indexInS;
                    break;
                }
            }
            if(chosenIndex >= S.size()) chosenIndex = S.size() - 1;
            
            return S.remove(chosenIndex);
        }
        
        public void releasePheromone() {
            double baseValue = 1 / solution.calcCost() + 0.5;
            for(int i = 0; i < taskIdList.length - 1; i++) {
                int u = taskIdList[i];
                int v = taskIdList[i+1];
                
                // --- [创新点：双层协同信息素] ---
                // 获取这两个任务的资源亲和度
                double affinity = vmPheromone[u][v];
                
                // 协同增益：如果它们经常在资源层“抱团”，就在序列层“放大”它们的吸引力
                double synergyBoost = 1.0 + (SYNERGY_FACTOR * affinity);
                
                pheromone[u][v] += baseValue * synergyBoost;
            }
        }

        public Solution getSolution() {
            return solution;
        }
    }
}