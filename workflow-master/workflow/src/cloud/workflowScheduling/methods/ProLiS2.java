////////package cloud.workflowScheduling.methods;
////////
////////import java.util.*;
////////import cloud.workflowScheduling.*;
////////import cloud.workflowScheduling.setting.*;
////////
////////public class ProLiS2 implements Scheduler {
////////	
////////	private double theta = 2;
////////	
////////	public ProLiS2(double theta){
////////		this.theta = theta;
////////	}
////////	public double getTheta() {
////////		return theta;
////////	}
/////////*===============修改==============================*/	
////////	public Solution schedule(Workflow wf) {
////////		wf.calcPURank(theta);
////////		List<Task> tasks = new ArrayList<Task>(wf);
////////		Collections.sort(tasks, new Task.PURankComparator()); 	
////////		Collections.reverse(tasks);	
////////		
////////		return buildViaTaskList(wf, tasks, wf.getDeadline());
////////	}
////////	
//////////	public Solution schedule(Workflow wf) {
//////////	    // 1. 使用新的 Rank 计算方法 (替代原来的 wf.calcPURank(theta))
//////////	    // 注意：你需要在 Workflow 类里加上上面的 calcRigidityRank 方法
//////////	    // 或者直接在这里写逻辑，不改动 Workflow 类
//////////	    wf.calcRigidityRank(); 
//////////	    
//////////	    List<Task> tasks = new ArrayList<Task>(wf);
//////////	    
//////////	    // 2. 使用增强的比较器进行排序
//////////	    Collections.sort(tasks, new RigidityParallelComparator());
//////////	    
//////////	    // 注意：原来的代码里可能有 Collections.reverse(tasks)，
//////////	    // 但我的 Comparator 已经是降序了(rank2, rank1)，所以不需要 reverse。
//////////	    // 如果你保留 reverse，请把 Comparator 改成升序。
//////////	    
//////////	    return buildViaTaskList(wf, tasks, wf.getDeadline());
//////////	}
////////	
////////	
////////	Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
////////		int violationCount = 0;		
////////		Solution solution = new Solution();
////////		double CPLength = wf.get(0).getpURank(); 	
////////		
////////		// 全局放缩比例 (例如 1.5 倍)
////////		double globalRatio = deadline / CPLength;
////////
////////		for(int i = 1; i < tasks.size(); i++){		
////////			Task task = tasks.get(i);
////////			
////////			// 1. ProLiS 原始计算的截止期 (包含虚假松弛)
////////			double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
////////			double proSubDeadline = naturalFinishTime * globalRatio;
////////			
////////			// --- 核心修正：去除网络传输的虚假松弛 ---
////////			
////////			// 计算该任务之后必须发生的“刚性”网络传输时间
////////			// 也就是出边中最大的传输时间 (因为传输是并行的或者受限于最大的一条)
////////			double maxNetworkTime = 0;
////////			for(Edge e : task.getOutEdges()) {
////////				// 获取这条边的传输时间
////////				double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
////////				if(transferTime > maxNetworkTime) {
////////					maxNetworkTime = transferTime;
////////				}
////////			}
////////			
////////			// 如果 globalRatio > 1.0，说明 ProLiS 错误地放大了 maxNetworkTime
////////			// 我们需要把这部分“多给的时间”扣回来
////////			if (globalRatio > 1.0) {
////////				double fakeSlack = maxNetworkTime * (globalRatio - 1.0);
////////				proSubDeadline -= fakeSlack;
////////			}
////////			
////////			// ------------------------------------
////////			
////////			// 边界检查：防止扣过头 (虽然理论上不会，但要防御性编程)
////////			// 还要保证不能超过总 Deadline
////////			if (proSubDeadline > deadline) {
////////				proSubDeadline = deadline;
////////			}
////////			
////////			// 2. 只有当截止期太紧导致无解时，才回退到 EFT 策略 (保持原代码逻辑)
////////			Allocation alloc = getMinCostVM(task, solution, proSubDeadline, i);
////////
////////			if(alloc == null){			
////////				alloc = getMinEFTVM(task, solution, proSubDeadline, i);
////////				VM vm = alloc.getVM();
////////				while(alloc.getFinishTime() > proSubDeadline + Evaluate.E && vm.getType() < VM.FASTEST){
////////					solution.updateVM(vm);			
////////					alloc.setStartTime(solution.calcEST(task, vm));
////////					alloc.setFinishTime(solution.calcEST(task, vm) + task.getTaskSize()/vm.getSpeed());
////////				}
////////				if(alloc.getFinishTime() > proSubDeadline + Evaluate.E)
////////					violationCount ++;
////////			}
////////			if(i == 1)		
////////				solution.addTaskToVM(alloc.getVM(), tasks.get(0), alloc.getStartTime(), true);
////////			solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);	
////////		}
////////		
////////		return solution;
////////	}
////////	
////////	// ---------------- 下面的方法保持不变 ----------------
////////    // 请保留原本的 getMinCostVM 和 getMinEFTVM 方法
////////  //=================================修改=================================================  
//////////	private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, int taskIndex){
//////////		double minIncreasedCost = Double.MAX_VALUE;	
//////////		VM selectedVM = null;
//////////		double selectedStartTime = 0;
//////////		
//////////		double maxOutTime = 0;	
//////////		for(Edge e : task.getOutEdges())
//////////			maxOutTime = Math.max(maxOutTime, e.getDataSize());
//////////		maxOutTime /= VM.NETWORK_SPEED;
//////////		
//////////		double startTime, finishTime;
//////////		for(VM vm : solution.keySet()){	
//////////			startTime = solution.calcEST(task, vm); 
//////////			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
//////////			if(finishTime > subDeadline + Evaluate.E)   
//////////				continue;
//////////			
//////////			double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
//////////			double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
//////////			double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
//////////			if(increasedCost < minIncreasedCost){ 
//////////				minIncreasedCost = increasedCost;
//////////				selectedVM = vm;
//////////				selectedStartTime = startTime;
//////////			}
//////////		}
//////////
//////////		int selectedI = -1;				
//////////		startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
//////////		for(int k = 0 ; k<VM.TYPE_NO; k++){
//////////			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
//////////			if(finishTime > subDeadline + Evaluate.E)	
//////////				continue;
//////////			
//////////			double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
//////////			if(increasedCost < minIncreasedCost){
//////////				minIncreasedCost = increasedCost;
//////////				selectedI = k;
//////////				selectedStartTime = startTime;
//////////			}
//////////		}
//////////		if(selectedI != -1)
//////////			selectedVM = new VM(selectedI);
//////////		
//////////		if(selectedVM == null)
//////////			return null;
//////////		else
//////////			return new Allocation(selectedVM, task, selectedStartTime);
//////////	}
////////	
////////	
////////	// --- 核心改进点：Cost-Time Efficiency (CTE) Selection ---
////////	
////////	private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, int taskIndex){
////////		double minIncreasedCost = Double.MAX_VALUE;	
////////		VM selectedVM = null;
////////		double selectedStartTime = 0;
////////		// 新增：记录当前最优选择的完成时间，用于同价PK
////////		double minFinishTimeInBestCost = Double.MAX_VALUE;
////////		
////////		double maxOutTime = 0;	
////////		for(Edge e : task.getOutEdges())
////////			maxOutTime = Math.max(maxOutTime, e.getDataSize());
////////		maxOutTime /= VM.NETWORK_SPEED;
////////		
////////		double startTime, finishTime;
////////		
////////		// 1. 遍历已有 VM (Reuse)
////////		for(VM vm : solution.keySet()){	
////////			startTime = solution.calcEST(task, vm); 
////////			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
////////			if(finishTime > subDeadline + Evaluate.E)   
////////				continue;
////////			
////////			double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
////////			double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
////////			double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
////////			
////////			// [改进逻辑]
////////			// 如果 成本更低 -> 选它
////////			if(increasedCost < minIncreasedCost - Evaluate.E){ 
////////				minIncreasedCost = increasedCost;
////////				selectedVM = vm;
////////				selectedStartTime = startTime;
////////				minFinishTimeInBestCost = finishTime;
////////			}
////////			// 如果 成本几乎一样 (浮点数误差) -> 选跑得更快的！
////////			// 这能隐式地通过 Data Locality (同机传输时间=0) 来优化性能
////////			else if (Math.abs(increasedCost - minIncreasedCost) < Evaluate.E) {
////////				if (finishTime < minFinishTimeInBestCost) {
////////					selectedVM = vm;
////////					selectedStartTime = startTime;
////////					minFinishTimeInBestCost = finishTime;
////////				}
////////			}
////////		}
////////
////////		// 2. 遍历新 VM (New Instance)
////////		int selectedI = -1;				
////////		startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
////////		for(int k = 0 ; k<VM.TYPE_NO; k++){
////////			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
////////			if(finishTime > subDeadline + Evaluate.E)	
////////				continue;
////////			
////////			double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
////////			
////////			// [改进逻辑] 同样的同价优选策略
////////			if(increasedCost < minIncreasedCost - Evaluate.E){
////////				minIncreasedCost = increasedCost;
////////				selectedI = k;
////////				selectedStartTime = startTime;
////////				minFinishTimeInBestCost = finishTime;
////////				selectedVM = null; // 标记为新VM
////////			}
////////			else if (Math.abs(increasedCost - minIncreasedCost) < Evaluate.E) {
////////				if (finishTime < minFinishTimeInBestCost) {
////////					selectedI = k;
////////					selectedStartTime = startTime;
////////					minFinishTimeInBestCost = finishTime;
////////					selectedVM = null;
////////				}
////////			}
////////		}
////////		
////////		if(selectedVM != null)
////////			return new Allocation(selectedVM, task, selectedStartTime);
////////		else if (selectedI != -1)
////////			return new Allocation(new VM(selectedI), task, selectedStartTime);
////////		else 
////////			return null;
////////	}
////////	
////////	
////////	private Allocation getMinEFTVM(Task task, Solution solution, double subDeadline, int taskIndex){
////////		VM selectedVM = null;				
////////		double selectedStartTime = 0;
////////		double minEFT = Double.MAX_VALUE;
////////		
////////		double startTime, finishTime;
////////		for(VM vm : solution.keySet()){			
////////			startTime = solution.calcEST(task, vm); 
////////			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
////////			if(finishTime < minEFT){
////////				minEFT = finishTime;
////////				selectedVM = vm;
////////				selectedStartTime = startTime;
////////			}
////////		}
////////
////////		if(selectedVM==null ){		
////////			startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
////////			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
////////			if(finishTime < minEFT){
////////				minEFT = finishTime;
////////				selectedStartTime = startTime;
////////				selectedVM = new VM(VM.FASTEST);
////////			}
////////		}
////////		return  new Allocation(selectedVM, task, selectedStartTime);
////////	}
////////}
////////
////////
/////////*-============================添加=================================*/
//////////定义在 ProLiS.java 内部或作为独立类
////////class RigidityParallelComparator implements Comparator<Task> {
//////// @Override
//////// public int compare(Task t1, Task t2) {
////////     // Entry 和 Exit 保持原有逻辑
////////     if(t1.getName().equals("entry") || t2.getName().equals("exit")) return 1;
////////     if(t1.getName().equals("exit") || t2.getName().equals("entry")) return -1;
////////     
////////     double rank1 = t1.getpURank();
////////     double rank2 = t2.getpURank();
////////     
////////     // 1. 第一优先级：刚性 Rank (大者优先)
////////     // 使用一个极小的 Epsilon 防止浮点数误差
////////     if (Math.abs(rank1 - rank2) > 0.00001) {
////////         return Double.compare(rank2, rank1); // 降序：大的排前面
////////     }
////////     
////////     // 2. 第二优先级 (Tie-Breaker)：出度 (Parallelism Potential)
////////     // Rank 差不多时，谁的孩子多，谁先走。这样能解锁更多并行度。
////////     int out1 = t1.getOutEdges().size();
////////     int out2 = t2.getOutEdges().size();
////////     
////////     if (out1 != out2) {
////////         return Integer.compare(out2, out1); // 降序：出度大的排前面
////////     }
////////     
////////     // 3. 第三优先级：子孙总数 (更深层的解锁能力，可选)
////////     // 简单起见，这里可以用 ID 兜底
////////     return Integer.compare(t1.getId(), t2.getId());
//////// }
////////}



package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

public class ProLiS2 implements Scheduler {
	
	private double theta = 2;
	
	public ProLiS2(double theta){
		this.theta = theta;
	}
	public double getTheta() {
		return theta;
	}
	
	public Solution schedule(Workflow wf) {
		wf.calcPURank(theta);
		List<Task> tasks = new ArrayList<Task>(wf);
		Collections.sort(tasks, new Task.PURankComparator()); 	
		Collections.reverse(tasks);	
		
		return buildViaTaskList(wf, tasks, wf.getDeadline());
	}
	
	Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
		int violationCount = 0;		
		Solution solution = new Solution();
		double CPLength = wf.get(0).getpURank(); 	
		
		// 全局放缩比例 (例如 1.5 倍)
		double globalRatio = deadline / CPLength;

		for(int i = 1; i < tasks.size(); i++){		
			Task task = tasks.get(i);
			
			// 1. ProLiS 原始计算的截止期 (包含虚假松弛)
			double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
			double proSubDeadline = naturalFinishTime * globalRatio;
			
			// --- 核心修正：去除网络传输的虚假松弛 ---
			
			// 计算该任务之后必须发生的“刚性”网络传输时间
			// 也就是出边中最大的传输时间 (因为传输是并行的或者受限于最大的一条)
			double maxNetworkTime = 0;
			for(Edge e : task.getOutEdges()) {
				// 获取这条边的传输时间
				double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
				if(transferTime > maxNetworkTime) {
					maxNetworkTime = transferTime;
				}
			}
			
			// 如果 globalRatio > 1.0，说明 ProLiS 错误地放大了 maxNetworkTime
			// 我们需要把这部分“多给的时间”扣回来
			if (globalRatio > 1.0) {
				double fakeSlack = maxNetworkTime * (globalRatio - 1.0);
				proSubDeadline -= fakeSlack;
			}
			
			// ------------------------------------
			
			// 边界检查：防止扣过头 (虽然理论上不会，但要防御性编程)
			// 还要保证不能超过总 Deadline
			if (proSubDeadline > deadline) {
				proSubDeadline = deadline;
			}
			
			// 2. 只有当截止期太紧导致无解时，才回退到 EFT 策略 (保持原代码逻辑)
			Allocation alloc = getMinCostVM(task, solution, proSubDeadline, i);

			if(alloc == null){			
				alloc = getMinEFTVM(task, solution, proSubDeadline, i);
				VM vm = alloc.getVM();
				while(alloc.getFinishTime() > proSubDeadline + Evaluate.E && vm.getType() < VM.FASTEST){
					solution.updateVM(vm);			
					alloc.setStartTime(solution.calcEST(task, vm));
					alloc.setFinishTime(solution.calcEST(task, vm) + task.getTaskSize()/vm.getSpeed());
				}
				if(alloc.getFinishTime() > proSubDeadline + Evaluate.E)
					violationCount ++;
			}
			if(i == 1)		
				solution.addTaskToVM(alloc.getVM(), tasks.get(0), alloc.getStartTime(), true);
			solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);	
		}
		
		return solution;
	}
	
	// ---------------- 下面的方法保持不变 ----------------
    // 请保留原本的 getMinCostVM 和 getMinEFTVM 方法
    
	private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, int taskIndex){
		double minIncreasedCost = Double.MAX_VALUE;	
		VM selectedVM = null;
		double selectedStartTime = 0;
		
		double maxOutTime = 0;	
		for(Edge e : task.getOutEdges())
			maxOutTime = Math.max(maxOutTime, e.getDataSize());
		maxOutTime /= VM.NETWORK_SPEED;
		
		double startTime, finishTime;
		for(VM vm : solution.keySet()){	
			startTime = solution.calcEST(task, vm); 
			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
			if(finishTime > subDeadline + Evaluate.E)   
				continue;
			
			double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
			double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
			double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
			if(increasedCost < minIncreasedCost){ 
				minIncreasedCost = increasedCost;
				selectedVM = vm;
				selectedStartTime = startTime;
			}
		}

		int selectedI = -1;				
		startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
		for(int k = 0 ; k<VM.TYPE_NO; k++){
			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
			if(finishTime > subDeadline + Evaluate.E)	
				continue;
			
			double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
			if(increasedCost < minIncreasedCost){
				minIncreasedCost = increasedCost;
				selectedI = k;
				selectedStartTime = startTime;
			}
		}
		if(selectedI != -1)
			selectedVM = new VM(selectedI);
		
		if(selectedVM == null)
			return null;
		else
			return new Allocation(selectedVM, task, selectedStartTime);
	}
	
	private Allocation getMinEFTVM(Task task, Solution solution, double subDeadline, int taskIndex){
		VM selectedVM = null;				
		double selectedStartTime = 0;
		double minEFT = Double.MAX_VALUE;
		
		double startTime, finishTime;
		for(VM vm : solution.keySet()){			
			startTime = solution.calcEST(task, vm); 
			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
			if(finishTime < minEFT){
				minEFT = finishTime;
				selectedVM = vm;
				selectedStartTime = startTime;
			}
		}

		if(selectedVM==null ){		
			startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
			if(finishTime < minEFT){
				minEFT = finishTime;
				selectedStartTime = startTime;
				selectedVM = new VM(VM.FASTEST);
			}
		}
		return  new Allocation(selectedVM, task, selectedStartTime);
	}
}
////
////
////

//package cloud.workflowScheduling.methods;
//
//
//import java.util.*;
//import cloud.workflowScheduling.*;
//import cloud.workflowScheduling.setting.*;
//
//public class ProLiS2 implements Scheduler {
//	
//	private double theta = 2; // 建议保持 1.5 或 2.0，不要动
//	
//	public ProLiS2(double theta){
//		this.theta = theta;
//	}
//	public double getTheta() {
//		return theta;
//	}
//	
//	public Solution schedule(Workflow wf) {
//		// 1. 回归初心：使用原版 pURank
//		wf.calcPURank(theta);
//		
//		List<Task> tasks = new ArrayList<Task>(wf);
//		Collections.sort(tasks, new Task.PURankComparator()); 	
//		Collections.reverse(tasks);	
//		
//		return buildViaTaskList(wf, tasks, wf.getDeadline());
//	}
//	
//	Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
//		int violationCount = 0;		
//		Solution solution = new Solution();
//		double CPLength = wf.get(0).getpURank(); 	
//		
//		double globalRatio = deadline / CPLength;
//
//		for(int i = 1; i < tasks.size(); i++){		
//			Task task = tasks.get(i);
//			
//			// --- 保留上一轮成功的截止期修正 (Resource-Elasticity Awareness) ---
//			double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
//			double proSubDeadline = naturalFinishTime * globalRatio;
//			
//			double maxNetworkTime = 0;
//			for(Edge e : task.getOutEdges()) {
//				double transferTime = e.getDataSize() / VM.NETWORK_SPEED;
//				if(transferTime > maxNetworkTime) maxNetworkTime = transferTime;
//			}
//			
//			if (globalRatio > 1.0) {
//				double fakeSlack = maxNetworkTime * (globalRatio - 1.0);
//				proSubDeadline -= fakeSlack;
//			}
//			
//			if (proSubDeadline > deadline) proSubDeadline = deadline;
//			// -------------------------------------------------------------
//			
//			Allocation alloc = getMinCostVM(task, solution, proSubDeadline, i);
//
//			if(alloc == null){			
//				alloc = getMinEFTVM(task, solution, proSubDeadline, i);
//				
//				VM vm = alloc.getVM();
//				while(alloc.getFinishTime() > proSubDeadline + Evaluate.E && vm.getType() < VM.FASTEST){
//					solution.updateVM(vm);			
//					alloc.setStartTime(solution.calcEST(task, vm));
//					alloc.setFinishTime(solution.calcEST(task, vm) + task.getTaskSize()/vm.getSpeed());
//				}
//				if(alloc.getFinishTime() > proSubDeadline + Evaluate.E)
//					violationCount ++;
//			}
//			if(i == 1)		
//				solution.addTaskToVM(alloc.getVM(), tasks.get(0), alloc.getStartTime(), true);
//			solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);	
//		}
//		
//		return solution;
//	}
//	
//	// --- 核心改进点：Cost-Time Efficiency (CTE) Selection ---
//	
//	private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, int taskIndex){
//		double minIncreasedCost = Double.MAX_VALUE;	
//		VM selectedVM = null;
//		double selectedStartTime = 0;
//		// 新增：记录当前最优选择的完成时间，用于同价PK
//		double minFinishTimeInBestCost = Double.MAX_VALUE;
//		
//		double maxOutTime = 0;	
//		for(Edge e : task.getOutEdges())
//			maxOutTime = Math.max(maxOutTime, e.getDataSize());
//		maxOutTime /= VM.NETWORK_SPEED;
//		
//		double startTime, finishTime;
//		
//		// 1. 遍历已有 VM (Reuse)
//		for(VM vm : solution.keySet()){	
//			startTime = solution.calcEST(task, vm); 
//			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
//			if(finishTime > subDeadline + Evaluate.E)   
//				continue;
//			
//			double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
//			double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
//			double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
//			
//			// [改进逻辑]
//			// 如果 成本更低 -> 选它
//			if(increasedCost < minIncreasedCost - Evaluate.E){ 
//				minIncreasedCost = increasedCost;
//				selectedVM = vm;
//				selectedStartTime = startTime;
//				minFinishTimeInBestCost = finishTime;
//			}
//			// 如果 成本几乎一样 (浮点数误差) -> 选跑得更快的！
//			// 这能隐式地通过 Data Locality (同机传输时间=0) 来优化性能
//			else if (Math.abs(increasedCost - minIncreasedCost) < Evaluate.E) {
//				if (finishTime < minFinishTimeInBestCost) {
//					selectedVM = vm;
//					selectedStartTime = startTime;
//					minFinishTimeInBestCost = finishTime;
//				}
//			}
//		}
//
//		// 2. 遍历新 VM (New Instance)
//		int selectedI = -1;				
//		startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
//		for(int k = 0 ; k<VM.TYPE_NO; k++){
//			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
//			if(finishTime > subDeadline + Evaluate.E)	
//				continue;
//			
//			double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
//			
//			// [改进逻辑] 同样的同价优选策略
//			if(increasedCost < minIncreasedCost - Evaluate.E){
//				minIncreasedCost = increasedCost;
//				selectedI = k;
//				selectedStartTime = startTime;
//				minFinishTimeInBestCost = finishTime;
//				selectedVM = null; // 标记为新VM
//			}
//			else if (Math.abs(increasedCost - minIncreasedCost) < Evaluate.E) {
//				if (finishTime < minFinishTimeInBestCost) {
//					selectedI = k;
//					selectedStartTime = startTime;
//					minFinishTimeInBestCost = finishTime;
//					selectedVM = null;
//				}
//			}
//		}
//		
//		if(selectedVM != null)
//			return new Allocation(selectedVM, task, selectedStartTime);
//		else if (selectedI != -1)
//			return new Allocation(new VM(selectedI), task, selectedStartTime);
//		else 
//			return null;
//	}
//	
//	private Allocation getMinEFTVM(Task task, Solution solution, double subDeadline, int taskIndex){
//		// getMinEFTVM 本身就是追求时间的，不需要改动
//		VM selectedVM = null;				
//		double selectedStartTime = 0;
//		double minEFT = Double.MAX_VALUE;
//		
//		double startTime, finishTime;
//		for(VM vm : solution.keySet()){			
//			startTime = solution.calcEST(task, vm); 
//			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
//			if(finishTime < minEFT){
//				minEFT = finishTime;
//				selectedVM = vm;
//				selectedStartTime = startTime;
//			}
//		}
//
//		if(selectedVM==null ){		
//			startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
//			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
//			if(finishTime < minEFT){
//				minEFT = finishTime;
//				selectedStartTime = startTime;
//				selectedVM = new VM(VM.FASTEST);
//			}
//		}
//		return  new Allocation(selectedVM, task, selectedStartTime);
//	}
//}
//
//
