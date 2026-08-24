package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

public class ProLiS_SRS implements Scheduler {
	
	private double theta = 2;
	
	public ProLiS_SRS(double theta){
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
			
		//------------修改-----------
			// 修改后建议：
//			double leaseTime = (finishTime + maxOutTime) - startTime; // 加上传输时间
//			double increasedCost = Math.ceil(leaseTime / VM.INTERVAL) * VM.UNIT_COSTS[k];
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