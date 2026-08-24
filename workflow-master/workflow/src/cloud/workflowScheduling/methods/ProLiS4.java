//package cloud.workflowScheduling.methods;
//
//import java.util.*;
//import cloud.workflowScheduling.*;
//import cloud.workflowScheduling.setting.*;
//
///**
// * ProLiS4: Rigidity-Aware Probabilistic List Scheduling
// * (已修复 NullPointerException)
// */
//public class ProLiS4 implements Scheduler {
//	
//	private double theta = 1.5;
//	
//	public ProLiS4() {
//		this.theta = 1.5;
//	}
//	
//	public ProLiS4(double theta){
//		this.theta = theta;
//	}
//	
//	public double getTheta() {
//		return theta;
//	}
//	
//	@Override
//	public Solution schedule(Workflow wf) {
//		wf.calcPURank(theta);
//		List<Task> tasks = new ArrayList<Task>(wf);
//		Collections.sort(tasks, new Task.PURankComparator()); 	
//		Collections.reverse(tasks);	
//		
//		return buildViaTaskList(wf, tasks, wf.getDeadline());
//	}
//	
//	// 供 LACO4 调用，根据蚂蚁生成的 taskList 构建解
//	public Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
//		Solution solution = new Solution();
//		
//		// 关键路径长度 (包含计算和传输的期望值)
//		double CPLength = wf.get(0).getpURank(); 
//		
//		// 全局放缩比例
//		double globalRatio = deadline / CPLength;
//		if (globalRatio < 1.0) globalRatio = 1.0;
//
//		for(int i = 1; i < tasks.size(); i++){		
//			Task task = tasks.get(i);
//			
//			// === 创新点：刚性感知截止期计算 ===
//			
//			// 1. 原始 ProLiS 的比例分配
//			double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
//			// 初始子截止期（含水分）
//			double subDeadline = naturalFinishTime * globalRatio;
//			
//			// 2. 松弛剔除 (Slack Removal)
//			// 识别该任务必须的刚性传输时间（不可压缩部分）
//			double maxRigidTransTime = 0;
//			for(Edge e : task.getOutEdges()) {
//				double t = e.getDataSize() / (double)VM.NETWORK_SPEED;
//				if(t > maxRigidTransTime) maxRigidTransTime = t;
//			}
//			
//			// 如果 Ratio > 1，说明传输时间被错误地放大了，扣除虚假松弛
//			if (globalRatio > 1.0) {
//				double fakeSlack = maxRigidTransTime * (globalRatio - 1.0);
//				subDeadline -= fakeSlack;
//			}
//			
//			// 3. 安全阀：防止截止期过紧导致无解 (这里是报错修复点)
//			// -----------------------------------------------------------
//			// BUG FIX: 对于第一个任务(i==1)，不能调用 calcEST，因为父任务(Entry)还没调度。
//			// 直接使用 0 作为开始时间。
//			double currentEST;
//			if (i == 1) {
//				currentEST = 0; // VM.LAUNCH_TIME
//			} else {
//				currentEST = solution.calcEST(task, null);
//			}
//			
//			double minPossibleFinish = currentEST + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
//			// -----------------------------------------------------------
//			
//			if (subDeadline < minPossibleFinish) {
//				subDeadline = minPossibleFinish + Evaluate.E; 
//			}
//			if (subDeadline > deadline) subDeadline = deadline;
//
//			// === VM 选择 ===
//			Allocation alloc = getMinCostVM(task, solution, subDeadline, i);
//
//			// 兜底逻辑：如果所有 VM 都无法满足刚性截止期，退化为 MinEFT
//			if(alloc == null){			
//				alloc = getMinEFTVM(task, solution, subDeadline, i);
//				// 尝试简单的升级策略 (保留原 ProLiS 逻辑)
//				VM vm = alloc.getVM();
//				while(alloc.getFinishTime() > subDeadline + Evaluate.E && vm.getType() < VM.FASTEST){
//					// 仅作逻辑示意，防止死循环直接跳出
//					break; 
//				}
//			}
//			
//			if(i == 1)		
//				solution.addTaskToVM(alloc.getVM(), tasks.get(0), alloc.getStartTime(), true);
//			solution.addTaskToVM(alloc.getVM(), task, alloc.getStartTime(), true);	
//		}
//		
//		return solution;
//	}
//	
//	private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, int taskIndex){
//		double minIncreasedCost = Double.MAX_VALUE;	
//		VM selectedVM = null;
//		double selectedStartTime = 0;
//		
//		double maxOutTime = 0;	
//		for(Edge e : task.getOutEdges())
//			maxOutTime = Math.max(maxOutTime, e.getDataSize());
//		maxOutTime /= VM.NETWORK_SPEED;
//		
//		double startTime, finishTime;
//		for(VM vm : solution.keySet()){	
//			startTime = solution.calcEST(task, vm); 
//			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
//			if(finishTime > subDeadline + Evaluate.E)   
//				continue;
//			
//			double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
//			double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
//			double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
//			if(increasedCost < minIncreasedCost){ 
//				minIncreasedCost = increasedCost;
//				selectedVM = vm;
//				selectedStartTime = startTime;
//			}
//		}
//
//		int selectedI = -1;		
//		// 这里原版逻辑已有保护：taskIndex==1 ? ... : calcEST
//		startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
//		
//		for(int k = 0 ; k<VM.TYPE_NO; k++){
//			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
//			if(finishTime > subDeadline + Evaluate.E)	
//				continue;
//			
//			double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
//			if(increasedCost < minIncreasedCost){
//				minIncreasedCost = increasedCost;
//				selectedI = k;
//				selectedStartTime = startTime;
//			}
//		}
//		if(selectedI != -1)
//			selectedVM = new VM(selectedI);
//		
//		if(selectedVM == null)
//			return null;
//		else
//			return new Allocation(selectedVM, task, selectedStartTime);
//	}
//	
//	private Allocation getMinEFTVM(Task task, Solution solution, double subDeadline, int taskIndex){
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



package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

public class ProLiS4 implements Scheduler {
	
	private double theta = 2;
	
	public ProLiS4(double theta){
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