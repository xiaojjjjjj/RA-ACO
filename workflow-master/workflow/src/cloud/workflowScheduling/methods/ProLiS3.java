package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

/**
 * ProLiS3: Advanced Heuristic Scheduler
 * 
 * 核心创新点：
 * 1. SRS (Slack Reservation Strategy): 
 *    基于资源竞争风险，主动预留系统级缓冲，防止高并发下的排队雪崩。
 * 2. Bottleneck Compensation: 
 *    识别汇聚节点 (Join Nodes)，给予额外的同步等待时间补偿。
 * 3. Cost-Time Pareto Optimization:
 *    在 VM 选择阶段，引入帕累托支配逻辑，在成本无差异时强制优化时间，
 *    隐式解决了数据传输的局部性问题。
 */
public class ProLiS3 implements Scheduler {
	
	private double theta = 1.5; // 保持 1.5 以对齐基准
	
	public ProLiS3() {
		this.theta = 1.5;
	}
	
	public ProLiS3(double theta){
		this.theta = theta;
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
	
	/**
	 * 核心构建方法 (可供 LACO3 调用)
	 */
	public Solution buildViaTaskList(Workflow wf, List<Task> tasks, double deadline) {
		int violationCount = 0;		
		Solution solution = new Solution();
		
		double CPLength = wf.get(0).getpURank(); 	
		double rawGlobalRatio = deadline / CPLength;
		
		// --- Innovation 1: Slack Reservation Strategy (SRS) ---
		// 动态决定预留多少松弛时间作为"抗风险资金"
		double reserveFactor;
		if (rawGlobalRatio < 1.2) {
			reserveFactor = 0.98; // 紧缩场景，保留 2%
		} else if (rawGlobalRatio < 2.0) {
			reserveFactor = 0.92; // 中等场景，保留 8%
		} else {
			reserveFactor = 0.85; // 宽松场景，保留 15% (逼迫选快 VM，防止拖延)
		}
		
		double effectiveRatio = 1.0 + (rawGlobalRatio - 1.0) * reserveFactor;

		for(int i = 1; i < tasks.size(); i++){		
			Task task = tasks.get(i);
			
			double naturalFinishTime = CPLength - task.getpURank() + task.getTaskSize()/VM.SPEEDS[VM.FASTEST];
			double proSubDeadline = naturalFinishTime * effectiveRatio;
			
			// --- Innovation 2: Bottleneck Compensation ---
			// 汇聚点 (In-Degree > 1) 风险高，回补松弛时间
			if (task.getInEdges().size() > 1) {
				proSubDeadline *= 1.05; 
			}

			// 边界防御
			if (proSubDeadline > deadline) {
				proSubDeadline = deadline;
			}
			
			Allocation alloc = getMinCostVM(task, solution, proSubDeadline, i);

			// 兜底逻辑 (Fail-safe)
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
	
	// --- Innovation 3: Cost-Time Pareto Optimization ---
	private Allocation getMinCostVM(Task task, Solution solution, double subDeadline, int taskIndex){
		double minIncreasedCost = Double.MAX_VALUE;	
		VM selectedVM = null;
		double selectedStartTime = 0;
		double minFinishTimeInBestCost = Double.MAX_VALUE; // 辅助变量
		
		double maxOutTime = 0;	
		for(Edge e : task.getOutEdges())
			maxOutTime = Math.max(maxOutTime, e.getDataSize());
		maxOutTime /= VM.NETWORK_SPEED;
		
		double startTime, finishTime;
		
		// 1. Reuse existing VMs
		for(VM vm : solution.keySet()){	
			startTime = solution.calcEST(task, vm); 
			finishTime = startTime + task.getTaskSize()/vm.getSpeed();
			
			if(finishTime > subDeadline + Evaluate.E)   
				continue;
			
			double newVMPeriod = finishTime + maxOutTime - solution.getVMLeaseStartTime(vm);
			double newVMTotalCost = Math.ceil(newVMPeriod/VM.INTERVAL) * vm.getUnitCost();
			double increasedCost = newVMTotalCost - solution.calcVMCost(vm); 
			
			// 逻辑 A: 发现更便宜的 -> 更新
			if(increasedCost < minIncreasedCost - Evaluate.E){ 
				minIncreasedCost = increasedCost;
				selectedVM = vm;
				selectedStartTime = startTime;
				minFinishTimeInBestCost = finishTime;
			}
			// 逻辑 B: 成本相同 -> 选完成时间更早的 (Pareto Domination)
			else if (Math.abs(increasedCost - minIncreasedCost) < Evaluate.E) {
				if (finishTime < minFinishTimeInBestCost) {
					selectedVM = vm;
					selectedStartTime = startTime;
					minFinishTimeInBestCost = finishTime;
				}
			}
		}

		// 2. New VMs
		int selectedI = -1;				
		startTime = taskIndex==1 ? VM.LAUNCH_TIME : solution.calcEST(task, null);
		for(int k = 0 ; k<VM.TYPE_NO; k++){
			finishTime = startTime + task.getTaskSize()/VM.SPEEDS[k];
			
			if(finishTime > subDeadline + Evaluate.E)	
				continue;
			
			double increasedCost = Math.ceil((finishTime - startTime)/VM.INTERVAL) * VM.UNIT_COSTS[k];
			
			if(increasedCost < minIncreasedCost - Evaluate.E){
				minIncreasedCost = increasedCost;
				selectedI = k;
				selectedStartTime = startTime;
				minFinishTimeInBestCost = finishTime;
				selectedVM = null; 
			}
			else if (Math.abs(increasedCost - minIncreasedCost) < Evaluate.E) {
				if (finishTime < minFinishTimeInBestCost) {
					selectedI = k;
					selectedStartTime = startTime;
					minFinishTimeInBestCost = finishTime;
					selectedVM = null;
				}
			}
		}
		
		if(selectedVM != null)
			return new Allocation(selectedVM, task, selectedStartTime);
		else if (selectedI != -1)
			return new Allocation(new VM(selectedI), task, selectedStartTime);
		else
			return null;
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