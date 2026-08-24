//package cloud.workflowScheduling.methods;
//
//import java.util.*;
//import cloud.workflowScheduling.setting.*;
//import cloud.workflowScheduling.Evaluate; // 确保引入了 Evaluate
//
//public class ProLiS6 implements Scheduler {
//    
//    private double theta = 2;
//    private Set<Edge> feedbackZeroEdges = new HashSet<Edge>();
//    
//    // 【新增】刚性因子：1.0 表示全扣(刚性)，0.5 表示只扣一半(柔性)
//    private double rigidityFactor = 1.0; 
//    
//    // 本地备用常量
//    private static final double EPSILON = 0.000001; 
//    
//    public ProLiS6(double theta){
//        this.theta = theta;
//    }
//    
//    public void setFeedbackEdges(Set<Edge> edges) {
//        this.feedbackZeroEdges = edges;
//    }
//
//    // 【新增】设置刚性因子的方法，供 LACO6 调用
//    public void setRigidityFactor(double factor) {
//        this.rigidityFactor = factor;
//    }
//
//    public double getTheta() {
//        return theta;
//    }
//    
//    @Override
//    public Solution schedule(Workflow wf) {
//        wf.calcPURank(theta);
//        
//        List<Task> tasks = new ArrayList<Task>(wf);
//        Collections.sort(tasks, new Task.PURankComparator());   
//        Collections.reverse(tasks); 
//        
//        return buildViaTaskList(wf, tasks, wf.getDeadline());
//    }
//    
//    // 反向 SRS：计算刚性最早开始时间
//    private Map<Task, Double> calcBackwardTightEST(Workflow wf, double globalRatio) {
//        Map<Task, Double> tightESTMap = new HashMap<>();
//        List<Task> allTasks = new ArrayList<Task>(wf);
//        
//        for (Task task : allTasks) {
//            double maxInNetworkTime = 0;
//            for (Edge e : task.getInEdges()) {
//                if (feedbackZeroEdges.contains(e)) continue; 
//                double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
//                if (transferTime > maxInNetworkTime) maxInNetworkTime = transferTime;
//            }
//            
//            double fakeInputSlack = 0;
//            if (globalRatio > 1.0) {
//                // 【核心修改】乘以 rigidityFactor 进行柔性扣除
//                fakeInputSlack = maxInNetworkTime * (globalRatio - 1.0) * rigidityFactor;
//            }
//            
//            // 使用 tLevel (静态最早开始) + 被扣除的松弛
//            tightESTMap.put(task, task.gettLevel() + fakeInputSlack);
//        }
//        return tightESTMap;
//    }
//    
//    Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
//        Solution solution = new Solution();
//        
//        double CPLength = (wf.size() > 0) ? wf.get(0).getpURank() : 0;
//        double globalRatio = (CPLength > 0) ? deadline / CPLength : 1.0;
//
//        // Step 1: 反向计算
//        Map<Task, Double> strictESTs = calcBackwardTightEST(wf, globalRatio);
//
//        for(int i = 0; i < tasks.size(); i++){      
//            Task task = tasks.get(i);
//            
//            // 处理 Entry
//            if(task.getName().equalsIgnoreCase("entry")) {
//                try {
//                    solution.addTaskToVM(new VM(VM.FASTEST), task, 0, true);
//                } catch (Exception e) {}
//                continue;
//            }
//            // 处理 Exit (可选，视具体实现而定)
//            if(task.getName().equalsIgnoreCase("exit")) {
//                Allocation alloc = getMinCostVM(task, solution, deadline, 0, i);
//                if(alloc != null) solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);
//                continue;
//            }
//
//            // Step 2: 正向 SRS
//            double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
//            double proSubDeadline = naturalFinishTime * globalRatio;
//            
//            double maxNetworkTime = 0;
//            for(Edge e : task.getOutEdges()) {
//                if (feedbackZeroEdges.contains(e)) continue;
//                double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
//                if(transferTime > maxNetworkTime) maxNetworkTime = transferTime;
//            }
//            
//            if (globalRatio > 1.0) {
//                // 【核心修改】乘以 rigidityFactor 进行柔性扣除
//                double fakeSlack = maxNetworkTime * (globalRatio - 1.0) * rigidityFactor;
//                proSubDeadline -= fakeSlack;
//            }
//            if (proSubDeadline > deadline) proSubDeadline = deadline;
//            
//            // 获取反向约束
//            Double val = strictESTs.get(task);
//            double strictMinStart = (val != null) ? val : 0.0;
//            
//            // 选择 VM
//            Allocation alloc = getMinCostVM(task, solution, proSubDeadline, strictMinStart, i);
//
//            // 回退策略：MinEFT
//            if(alloc == null){          
//                alloc = getMinEFTVM(task, solution, proSubDeadline, i);
//                VM vm = alloc.getVM();
//                
//                int loopGuard = 0;
//                while(alloc.getFinishTime() > proSubDeadline + EPSILON && vm.getType() < VM.FASTEST && loopGuard < 20){
//                    solution.updateVM(vm);          
//                    alloc.setStartTime(solution.calcEST(task, vm));
//                    alloc.setFinishTime(solution.calcEST(task, vm) + task.getTaskSize()/vm.getSpeed());
//                    loopGuard++;
//                }
//            }
//            
//            solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);  
//        }
//        
//        return solution;
//    }
//    
//    private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, double strictMinStart, int taskIndex){
//        double minIncreasedCost = Double.MAX_VALUE; 
//        VM selectedVM = null;
//        double selectedStartTime = 0;
//        
//        double maxOutTime = 0;  
//        for(Edge e : task.getOutEdges()) maxOutTime = Math.max(maxOutTime, e.getDataSize());
//        maxOutTime /= VM.NETWORK_SPEED;
//        
//        // 1. 遍历已有 VM
//        for(VM vm : solution.keySet()){ 
//            double physicalEST = solution.calcEST(task, vm);
//            double startTime = Math.max(physicalEST, strictMinStart);
//            double finishTime = startTime + task.getTaskSize()/vm.getSpeed();
//            
//            if(finishTime > subDeadline + EPSILON) continue;
//            
//            double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
//            double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
//            double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
//            
//            if(increasedCost < minIncreasedCost){ 
//                minIncreasedCost = increasedCost;
//                selectedVM = vm;
//                selectedStartTime = startTime;
//            }
//        }
//
//        // 2. 尝试新 VM
//        int selectedI = -1;             
//        double physicalESTNew = solution.calcEST(task, null);
//        double startTime = Math.max(physicalESTNew, strictMinStart); 
//
//        for(int k = 0 ; k<VM.TYPE_NO; k++){
//            double finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
//            if(finishTime > subDeadline + EPSILON) continue;
//            
//            double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
//            if(increasedCost < minIncreasedCost){
//                minIncreasedCost = increasedCost;
//                selectedI = k;
//                selectedStartTime = startTime;
//            }
//        }
//        if(selectedI != -1) selectedVM = new VM(selectedI);
//        
//        if(selectedVM == null) return null;
//        return new Allocation(selectedVM, task, selectedStartTime);
//    }
//    
//    private Allocation getMinEFTVM(Task task, Solution solution, double subDeadline, int taskIndex){
//        VM selectedVM = null;               
//        double selectedStartTime = 0;
//        double minEFT = Double.MAX_VALUE;
//        
//        for(VM vm : solution.keySet()){         
//            double startTime = solution.calcEST(task, vm); 
//            double finishTime = startTime + task.getTaskSize()/vm.getSpeed();
//            if(finishTime < minEFT){
//                minEFT = finishTime;
//                selectedVM = vm;
//                selectedStartTime = startTime;
//            }
//        }
//
//        if(selectedVM == null){      
//            double startTime = solution.calcEST(task, null);
//            double finishTime = startTime + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
//            if(finishTime < minEFT){
//                minEFT = finishTime;
//                selectedStartTime = startTime;
//                selectedVM = new VM(VM.FASTEST);
//            }
//        }
//        return new Allocation(selectedVM, task, selectedStartTime);
//    }
//}



package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.setting.*;
import cloud.workflowScheduling.Evaluate; // 确保引入

public class ProLiS6 implements Scheduler {
    
    private double theta = 2;
    // 1. 反馈机制
    private Set<Edge> feedbackZeroEdges = new HashSet<Edge>();
    // 2. 亲和度信息素
    private double[][] vmPheromone;
    // 3. 自适应刚性因子
    private double rigidityFactor = 1.0; 
    
    // 本地备用常量
    private static final double EPSILON = 0.000001; 
    // 亲和度折扣因子
    private static final double AFFINITY_DISCOUNT_FACTOR = 0.05;
    
    public ProLiS6(double theta){
        this.theta = theta;
    }
    
    public void setFeedbackEdges(Set<Edge> edges) {
        this.feedbackZeroEdges = edges;
    }

    public void setVMPheromone(double[][] ph) {
        this.vmPheromone = ph;
    }

    public void setRigidityFactor(double factor) {
        this.rigidityFactor = factor;
    }

    public double getTheta() {
        return theta;
    }
    
    @Override
    public Solution schedule(Workflow wf) {
        wf.calcPURank(theta);
        
        List<Task> tasks = new ArrayList<Task>(wf);
        Collections.sort(tasks, new Task.PURankComparator());   
        Collections.reverse(tasks); 
        
        return buildViaTaskList(wf, tasks, wf.getDeadline());
    }
    
    // 反向 SRS
    private Map<Task, Double> calcBackwardTightEST(Workflow wf, double globalRatio) {
        Map<Task, Double> tightESTMap = new HashMap<>();
        List<Task> allTasks = new ArrayList<Task>(wf);
        
        for (Task task : allTasks) {
            double maxInNetworkTime = 0;
            for (Edge e : task.getInEdges()) {
                if (feedbackZeroEdges.contains(e)) continue; 
                double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
                if (transferTime > maxInNetworkTime) maxInNetworkTime = transferTime;
            }
            
            double fakeInputSlack = 0;
            if (globalRatio > 1.0) {
                fakeInputSlack = maxInNetworkTime * (globalRatio - 1.0) * rigidityFactor;
            }
            
            tightESTMap.put(task, task.gettLevel() + fakeInputSlack);
        }
        return tightESTMap;
    }
    
    Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
        Solution solution = new Solution();
        
        double CPLength = (wf.size() > 0) ? wf.get(0).getpURank() : 0;
        double globalRatio = (CPLength > 0) ? deadline / CPLength : 1.0;

        // Step 1: 反向计算
        Map<Task, Double> strictESTs = calcBackwardTightEST(wf, globalRatio);

        for(int i = 0; i < tasks.size(); i++){      
            Task task = tasks.get(i);
            
            // 特殊处理 entry：直接分配（不占用时间）
            if(task.getName().equalsIgnoreCase("entry")) {
                try {
                    solution.addTaskToVM(new VM(VM.FASTEST), task, 0, true);
                } catch (Exception e) {}
                continue;
            }
            
            // 【修复】删除 exit 的特殊 continue 逻辑
            // 让 exit 任务进入下方的标准流程，这样如果 getMinCostVM 失败，
            // 它会触发 getMinEFTVM 回退策略，从而保证 exit 一定被调度。

            // Step 2: 正向 SRS
            double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
            double proSubDeadline = naturalFinishTime * globalRatio;
            
            double maxNetworkTime = 0;
            for(Edge e : task.getOutEdges()) {
                if (feedbackZeroEdges.contains(e)) continue;
                double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
                if(transferTime > maxNetworkTime) maxNetworkTime = transferTime;
            }
            
            if (globalRatio > 1.0) {
                double fakeSlack = maxNetworkTime * (globalRatio - 1.0) * rigidityFactor;
                proSubDeadline -= fakeSlack;
            }
            if (proSubDeadline > deadline) proSubDeadline = deadline;
            
            Double val = strictESTs.get(task);
            double strictMinStart = (val != null) ? val : 0.0;
            
            // 选择 VM
            Allocation alloc = getMinCostVM(task, solution, proSubDeadline, strictMinStart, i);

            // 回退策略：MinEFT (Exit 任务必须依赖这个来兜底)
            if(alloc == null){          
                alloc = getMinEFTVM(task, solution, proSubDeadline, i);
                VM vm = alloc.getVM();
                
                int loopGuard = 0;
                while(alloc.getFinishTime() > proSubDeadline + EPSILON && vm.getType() < VM.FASTEST && loopGuard < 20){
                    solution.updateVM(vm);          
                    alloc.setStartTime(solution.calcEST(task, vm));
                    alloc.setFinishTime(solution.calcEST(task, vm) + task.getTaskSize()/vm.getSpeed());
                    loopGuard++;
                }
            }
            
            solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);  
        }
        
        return solution;
    }
    
    private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, double strictMinStart, int taskIndex){
        double minMetric = Double.MAX_VALUE; 
        VM selectedVM = null;
        double selectedStartTime = 0;
        
        double maxOutTime = 0;  
        for(Edge e : task.getOutEdges()) maxOutTime = Math.max(maxOutTime, e.getDataSize());
        maxOutTime /= VM.NETWORK_SPEED;
        
        // 1. 遍历已有 VM
        for(VM vm : solution.keySet()){ 
            double physicalEST = solution.calcEST(task, vm);
            double startTime = Math.max(physicalEST, strictMinStart);
            double finishTime = startTime + task.getTaskSize()/vm.getSpeed();
            
            if(finishTime > subDeadline + EPSILON) continue;
            
            double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
            double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
            double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
            
            // 亲和度奖励
            double affinityBonus = 0;
            if (vmPheromone != null) {
                for (Edge e : task.getInEdges()) {
                    Task parent = e.getSource();
                    Allocation parentAlloc = solution.getRevMapping().get(parent);
                    if (parentAlloc != null && parentAlloc.getVM() == vm) {
                        affinityBonus += vmPheromone[parent.getId()][task.getId()];
                    }
                }
            }
            
            double comparisonMetric = increasedCost - (affinityBonus * AFFINITY_DISCOUNT_FACTOR);
            
            if(comparisonMetric < minMetric){ 
                minMetric = comparisonMetric;
                selectedVM = vm;
                selectedStartTime = startTime;
            }
        }

        // 2. 尝试新 VM
        int selectedI = -1;             
        double physicalESTNew = solution.calcEST(task, null);
        double startTime = Math.max(physicalESTNew, strictMinStart); 

        for(int k = 0 ; k<VM.TYPE_NO; k++){
            double finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
            if(finishTime > subDeadline + EPSILON) continue;
            
            double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
            double comparisonMetric = increasedCost; 

            if(comparisonMetric < minMetric){
                minMetric = comparisonMetric;
                selectedI = k;
                selectedStartTime = startTime;
            }
        }
        if(selectedI != -1) selectedVM = new VM(selectedI);
        
        if(selectedVM == null) return null;
        return new Allocation(selectedVM, task, selectedStartTime);
    }
    
    private Allocation getMinEFTVM(Task task, Solution solution, double subDeadline, int taskIndex){
        VM selectedVM = null;               
        double selectedStartTime = 0;
        double minEFT = Double.MAX_VALUE;
        
        for(VM vm : solution.keySet()){         
            double startTime = solution.calcEST(task, vm); 
            double finishTime = startTime + task.getTaskSize()/vm.getSpeed();
            if(finishTime < minEFT){
                minEFT = finishTime;
                selectedVM = vm;
                selectedStartTime = startTime;
            }
        }

        if(selectedVM == null){      
            double startTime = solution.calcEST(task, null);
            double finishTime = startTime + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
            if(finishTime < minEFT){
                minEFT = finishTime;
                selectedStartTime = startTime;
                selectedVM = new VM(VM.FASTEST);
            }
        }
        return new Allocation(selectedVM, task, selectedStartTime);
    }
}