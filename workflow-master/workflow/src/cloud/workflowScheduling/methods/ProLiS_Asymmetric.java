package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.setting.*;

public class ProLiS_Asymmetric implements Scheduler {
    
    private double theta = 1.5;
    
    // 接收来自 ACO 的资源亲和度信息素
    private double[][] vmPheromone; 
    
    // 自适应刚性因子 (由 LACO6 根据 CCR 计算并传入)
    private double rigidityFactor = 1.0;
    
    // 协同折扣因子：1.0 的亲和度相当于抵消 0.05 的成本
    private static final double AFFINITY_DISCOUNT_FACTOR = 0.05; 
    private static final double EPSILON = 0.000001; 

    public ProLiS_Asymmetric(double theta){
        this.theta = theta;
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
        // 预计算 PURank
        wf.calcPURank(theta);
        
        List<Task> tasks = new ArrayList<Task>(wf);
        Collections.sort(tasks, new Task.PURankComparator());   
        Collections.reverse(tasks); 
        
        return buildViaTaskList(wf, tasks, wf.getDeadline());
    }
    
    // 供 ACO 蚂蚁调用的接口
    public Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
        Solution solution = new Solution();
        
        double CPLength = (wf.size() > 0) ? wf.get(0).getpURank() : 0;
        double globalRatio = (CPLength > 0) ? deadline / CPLength : 1.0;

        for(int i = 0; i < tasks.size(); i++){      
            Task task = tasks.get(i);
            
            // 1. 特殊节点处理
            if(task.getName().equalsIgnoreCase("entry")) {
                try { solution.addTaskToVM(new VM(VM.FASTEST), task, 0, true); } catch (Exception e) {}
                continue;
            }
            // exit 节点走正常调度流程以确保闭环
            
            // 2. 计算基础截止期 (Proportional Deadline)
            double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
            double subDeadline = naturalFinishTime * globalRatio;
            
            // 3. [核心改进] 单向/非对称刚性挤压 (Asymmetric Forward SRS)
            // 只处理输出端的刚性水分，保留输入端的物理窗口宽度
            double maxOutTime = 0;
            for(Edge e : task.getOutEdges()) {
                double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
                if(transferTime > maxOutTime) maxOutTime = transferTime;
            }
            
            if (globalRatio > 1.0) {
                // 引入 rigidityFactor 进行自适应控制
                double fakeSlack = maxOutTime * (globalRatio - 1.0) * rigidityFactor;
                subDeadline -= fakeSlack;
            }
            
            // 边界防御
            if (subDeadline > deadline) subDeadline = deadline;
            
            // 4. 选择最佳 VM (结合亲和度协同)
            // 注意：strictMinStart 传 0，因为我们不再做反向挤压，直接用物理 EST
            Allocation alloc = getMinCostVM(task, solution, subDeadline, 0, i);

            // 5. 回退策略 (MinEFT)
            if(alloc == null){          
                alloc = getMinEFTVM(task, solution, subDeadline, i);
                VM vm = alloc.getVM();
                
                int loopGuard = 0;
                while(alloc.getFinishTime() > subDeadline + EPSILON && vm.getType() < VM.FASTEST && loopGuard < 20){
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
        double minMetric = Double.MAX_VALUE; // 使用 Metric 评价，而非纯 Cost
        VM selectedVM = null;
        double selectedStartTime = 0;
        
        double maxOutTime = 0;  
        for(Edge e : task.getOutEdges()) maxOutTime = Math.max(maxOutTime, e.getDataSize());
        maxOutTime /= VM.NETWORK_SPEED;
        
        // --- A. 遍历已有 VM ---
        for(VM vm : solution.keySet()){ 
            // 计算物理 EST (不加人为推迟)
            double physicalEST = solution.calcEST(task, vm);
            double startTime = Math.max(physicalEST, strictMinStart);
            double finishTime = startTime + task.getTaskSize()/vm.getSpeed();
            
            if(finishTime > subDeadline + EPSILON) continue;
            
            double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
            double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
            double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
            
            // [协同核心] 计算亲和度奖励
            double affinityBonus = 0;
            if (vmPheromone != null) {
                for (Edge e : task.getInEdges()) {
                    Task parent = e.getSource();
                    Allocation parentAlloc = solution.getRevMapping().get(parent);
                    // 如果父任务也在这个 VM 上
                    if (parentAlloc != null && parentAlloc.getVM() == vm) {
                        // 累加亲和度
                        affinityBonus += vmPheromone[parent.getId()][task.getId()];
                    }
                }
            }
            
            // 综合评价指标 = 真实成本增量 - (亲和度 * 折扣因子)
            // 即使 increasedCost 略高，如果 affinityBonus 很高，Metric 也会很低，从而被选中
            double comparisonMetric = increasedCost - (affinityBonus * AFFINITY_DISCOUNT_FACTOR);
            
            if(comparisonMetric < minMetric){ 
                minMetric = comparisonMetric;
                selectedVM = vm;
                selectedStartTime = startTime;
            }
        }

        // --- B. 尝试新 VM ---
        int selectedI = -1;             
        double physicalESTNew = solution.calcEST(task, null); // 新 VM 无需等待计算资源，只需等数据
        double startTime = Math.max(physicalESTNew, strictMinStart); 

        for(int k = 0 ; k<VM.TYPE_NO; k++){
            double finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
            if(finishTime > subDeadline + EPSILON) continue;
            
            double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
            // 新 VM 没有 affinityBonus (因为它是空的)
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