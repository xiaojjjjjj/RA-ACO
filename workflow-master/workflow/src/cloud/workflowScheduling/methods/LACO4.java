//package cloud.workflowScheduling.methods;
//
//import static java.lang.Math.*;
//import java.util.*;
//import cloud.workflowScheduling.setting.*;
//
///**
// * LACO4: Rigidity-Driven Ant Colony Optimization
// * 创新点：
// * 1. 混合刚性启发式 (Hybrid Rigidity Heuristic): 结合刚性压力(Rigidity Pressure)和概率Rank。
// * 2. 粘性费洛蒙 (Sticky Pheromone): 专门奖励同机部署(Co-location)的父子任务。
// * 3. 双层更新机制。
// */
//public class LACO4 implements Scheduler {
//	// 参数设置
//	private static final double ALPHA = 1.0; // 标准费洛蒙权重
//	private static final double BETA = 2.0;  // 启发式权重
//	private static final double GAMMA = 2.5; // 粘性费洛蒙权重 (创新参数)
//	
//	private static final double EVAP_RATIO = 0.8;
//	private static final int NO_OF_ITE = 50;
//	private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE*0.7);
//	private static final int NO_OF_ANTS = 20;
//	
//	private double[][] pheromone;       // 标准次序费洛蒙
//	private double[][] stickyPheromone; // 粘性费洛蒙 (Sticky Pheromone)
//	private double[] rigidityHeuristic; // 混合刚性启发式信息
//	
//	private Workflow wf;
//	private ProLiS4 pds4 = new ProLiS4(); // 使用改进版的 ProLiS4 作为构建器
//	
//	private double epsilonDeadline;
//	
//	@Override
//	public Solution schedule(Workflow wf) {
//		this.wf = wf;
//		int size = wf.size();
//		
//		// 1. 初始化矩阵
//		rigidityHeuristic = new double[size];
//		pheromone = new double[size][size];
//		stickyPheromone = new double[size][size]; // 粘性矩阵
//		
//		for(int i = 0; i < size; i++) {
//			for(int j = 0; j < size; j++) {
//				pheromone[i][j] = 1.0;
//				// 粘性费洛蒙初始化：如果有数据边，则为1，否则为0
//				// 这里需要判断 i->j 是否有边。由于没有直接的API判断任意两点，我们可以在蚂蚁游走时动态判断
//				// 或者统一初始化为 1.0 (仅对有依赖的生效)
//				stickyPheromone[i][j] = 1.0; 
//			}
//		}
//
//		// 2. 预计算 混合刚性启发式信息 (Point 1: Heuristic)
//		wf.calcPURank(pds4.getTheta()); // 先计算概率 Rank
//		double fastestSpeed = VM.SPEEDS[VM.FASTEST];
//		
//		for(Task t : wf) {
//			// 计算刚性压力 (Rigidity Pressure)
//			double maxInEdgeTime = 0;
//			for(Edge e : t.getInEdges()) {
//				double transTime = e.getDataSize() / (double)VM.NETWORK_SPEED;
//				if(transTime > maxInEdgeTime) maxInEdgeTime = transTime;
//			}
//			
//			double elasticTime = t.getTaskSize() / fastestSpeed;
//			// 压力值 = 刚性时间 / (弹性时间 + epsilon)
//			double rigidityPressure = maxInEdgeTime / (elasticTime + 0.0001);
//			
//			// 混合启发式 = (刚性压力 + 基础权重) * 概率Rank
//			// 基础权重 0.5 是为了防止纯计算任务启发式为0
//			rigidityHeuristic[t.getId()] = (rigidityPressure + 0.5) * t.getpURank();
//		}
//
//		// 3. 迭代主循环
//		Benchmarks bench = new Benchmarks(wf);
//		double maxMakespan = bench.getCheapSchedule().calcMakespan();
//		Ant gbAnt = null; // Global Best Ant
//		
//		for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
//			
//			// 动态松弛截止期 (Epsilon Deadline)
//			if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
//				epsilonDeadline = wf.getDeadline();
//			else
//				epsilonDeadline = wf.getDeadline() +
//					(maxMakespan - wf.getDeadline()) * Math.pow((1-(double)iterIndex/NO_OF_EPSILON_ITE), 4);
//			
//			Ant lbAnt = null; // Local Best Ant
//			Ant[] ants = new Ant[NO_OF_ANTS];
//			
//			// 3.1 蚂蚁构建解
//			for(int antId = 0; antId < NO_OF_ANTS; antId++){
//				ants[antId] = new Ant();
//				ants[antId].constructASolution();
//				if(lbAnt == null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline))
//					lbAnt = ants[antId];
//			}
//			
//			// 3.2 费洛蒙挥发 (Evaporation)
//			for(int i = 0; i < size; i++) {
//				for(int j = 0; j < size; j++) {
//					pheromone[i][j] *= EVAP_RATIO;
//					stickyPheromone[i][j] *= EVAP_RATIO; // 粘性也挥发
//				}
//			}
//			
//			// 3.3 费洛蒙更新 (Deposit)
//			// 只有最优蚂蚁释放费洛蒙 (MMAS策略)
//			Ant bestIterAnt = (gbAnt != null && random() > 0.9) ? gbAnt : lbAnt;
//			bestIterAnt.releasePheromone(); // 释放双层费洛蒙
//			
//			// 限制范围 (MMAS)
//			limitPheromone(pheromone);
//			limitPheromone(stickyPheromone); // 限制粘性费洛蒙
//			
//			// 更新全局最优
//			if(gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
//				gbAnt = lbAnt;
//				System.out.printf("Iteration index：%3d\t%5.2f\t%5.2f\t%5.2f\n",
//						iterIndex, gbAnt.getSolution().calcCost(), gbAnt.getSolution().calcMakespan(), epsilonDeadline);
//			}
//		}
//		return gbAnt.getSolution();
//	}
//	
//	private void limitPheromone(double[][] phero) {
//		int size = phero.length;
//		for(int i=0; i<size; i++){
//			for(int j=0; j<size; j++){
//				if(phero[i][j] > 1.0) phero[i][j] = 1.0;
//				else if(phero[i][j] < 0.2) phero[i][j] = 0.2;
//			}
//		}
//	}
//	
//	// --- 内部类：蚂蚁 ---
//    private class Ant {
//		private Solution solution;
//		private int[] taskIdList = new int[wf.size()]; // 记录路径
//		
//		public Solution constructASolution(){
//    		List<Task> L = new ArrayList<Task>(); 
//    		List<Task> S = new ArrayList<Task>(); // Ready Set
//    		S.add(wf.get(0));		
//
//    		for(Task t : wf) t.setTopoCount(0);
//    		
//    		int tIndex = 0;
//    		while(S.size() > 0){
//    			Task task;       
//    			if(tIndex == 0)	
//    				task = S.remove(0); // entry task
//    			else
//    				task = chooseNextTask(taskIdList[tIndex-1], S); // 传入上一个任务ID
//    			
//    			taskIdList[tIndex] = task.getId();
//    			tIndex++;
//    			L.add(task);
//        		
//    			for(Edge e : task.getOutEdges()){
//    				Task child = e.getDestination();
//    				child.setTopoCount(child.getTopoCount() + 1);
//    				if(child.getTopoCount() == child.getInEdges().size())
//    					S.add(child);		
//    			}
//    		}
//
//    		// 使用 ProLiS4 (含松弛剔除) 来构建最终解
//    		solution = pds4.buildViaTaskList(wf, L, epsilonDeadline);
//    		return solution;
//    	}
//        
//        private Task chooseNextTask(int curTaskId, List<Task> S) {
//            double sum = 0;
//            double[] probs = new double[S.size()];
//            
//            // 计算转移概率 (Point 2 & 3: Transition Probability)
//            for (int k = 0; k < S.size(); k++) {
//            	Task nextTask = S.get(k);
//            	int nextId = nextTask.getId();
//            	
//            	// 1. 标准费洛蒙 (Ordering)
//            	double tau = pow(pheromone[curTaskId][nextId], ALPHA);
//            	
//            	// 2. 混合刚性启发式 (Heuristic)
//            	double eta = pow(rigidityHeuristic[nextId], BETA);
//            	
//            	// 3. 粘性费洛蒙 (Stickiness)
//            	// 检查是否有数据依赖 (curTask -> nextTask)
//            	double rhoVal = 1.0;
//            	boolean hasDependency = false;
//            	for (Edge e : nextTask.getInEdges()) {
//            		if (e.getSource().getId() == curTaskId) {
//            			hasDependency = true;
//            			break;
//            		}
//            	}
//            	
//            	if (hasDependency) {
//            		// 如果有直接依赖，应用粘性费洛蒙
//            		rhoVal = stickyPheromone[curTaskId][nextId];
//            	}
//            	double rho = pow(rhoVal, GAMMA);
//            	
//            	probs[k] = tau * eta * rho;
//            	sum += probs[k];
//            }
//            
//            // 轮盘赌选择
//            double slice = sum * random();
//            double acc = 0;			
//            for (int k = 0; k < S.size(); k++) {
//            	acc += probs[k];
//            	if (acc >= slice) {
//            		return S.remove(k);
//            	}
//            }
//            return S.remove(S.size() - 1); // Fallback
//        }
//    	
//        public void releasePheromone() {
//        	// 1. 更新标准费洛蒙 (基于 Cost)
//        	double globalReward = 1.0 / solution.calcCost() + 0.5;
//        	for(int i = 0; i < taskIdList.length - 1; i++) {
//        		pheromone[taskIdList[i]][taskIdList[i+1]] += globalReward;
//        	}
//        	
//        	// 2. 更新粘性费洛蒙 (Point 3: Stickiness Update)
//        	// 遍历整个 DAG，检查每一条边的父子任务是否同机部署
//        	HashMap<Task, Allocation> mapping = solution.getRevMapping();
//        	
//        	for(Task parent : wf) {
//        		for(Edge edge : parent.getOutEdges()) {
//        			Task child = edge.getDestination();
//        			int u = parent.getId();
//        			int v = child.getId();
//        			
//        			Allocation allocU = mapping.get(parent);
//        			Allocation allocV = mapping.get(child);
//        			
//        			if(allocU != null && allocV != null) {
//        				// 检查是否在同一个 VM
//        				if (allocU.getVM() == allocV.getVM()) {
//        					// 成功粘合！给予重奖
//        					// 奖励大小与节省的刚性传输时间成正比
//        					double rigidTimeSaved = edge.getDataSize() / (double)VM.NETWORK_SPEED;
//        					// 归一化系数 (避免奖励过大)
//        					double normFactor = 10.0; 
//        					double stickyReward = (rigidTimeSaved / normFactor) + 0.5;
//        					
//        					stickyPheromone[u][v] += stickyReward;
//        				}
//        			}
//        		}
//        	}
//        }
//
//    	public Solution getSolution() {
//			return solution;
//		}
//
//		@Override
//		public String toString() {
//			return "Ant [cost=" + solution.calcCost() + ", makespan=" + solution.calcMakespan()+ "]";
//		}
//    }
//}


package cloud.workflowScheduling.methods;

import static java.lang.Math.*;
import java.util.*;
import cloud.workflowScheduling.setting.*;

/**
 * LACO4: Rigidity-Driven Ant Colony Optimization
 * 适配算法：ProLiS_SRS (Slack Removal Strategy)
 * 
 * 核心机制：
 * 1. 混合刚性启发式 (Hybrid Rigidity Heuristic): 引导蚂蚁优先调度传输瓶颈大的任务。
 * 2. 粘性费洛蒙 (Sticky Pheromone): 显式奖励父子任务的同机部署(Co-location)。
 * 3. 委托构建: 使用 ProLiS_SRS 的 buildViaTaskList 进行最终资源分配。
 */
public class LACO4 implements Scheduler {
    // === ACO 参数 ===
    private static final double ALPHA = 1.0; // 标准费洛蒙权重 (次序)
    private static final double BETA = 2.0;  // 启发式权重 (刚性+Rank)
    private static final double GAMMA = 2.5; // 粘性费洛蒙权重 (同机部署) - 核心创新参数
    
    private static final double EVAP_RATIO = 0.8; // 挥发率
    private static final int NO_OF_ITE = 50;      // 迭代次数
    private static final int NO_OF_EPSILON_ITE = (int)(NO_OF_ITE * 0.7);
    private static final int NO_OF_ANTS = 20;     // 蚂蚁数量
    
    // === 数据结构 ===
    private double[][] pheromone;       // 标准次序费洛蒙 [i][j] 表示 i 后面接 j
    private double[][] stickyPheromone; // 粘性费洛蒙 [i][j] 表示 i 和 j 在同一VM
    private double[] rigidityHeuristic; // 混合刚性启发式信息
    
    private Workflow wf;
    private ProLiS_SRS proLisSRS;       // 引用你的 ProLiS_SRS 实例
    private double epsilonDeadline;     // 动态松弛截止期
    
    public LACO4() {
        // 默认使用 theta=2.0 (与你 ProLiS_SRS 中的默认值一致，或者你可以传入)
        this.proLisSRS = new ProLiS_SRS(2.0); 
    }

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        int size = wf.size();
        
        // 1. 初始化矩阵
        // rigidityHeuristic 在下面计算
        pheromone = new double[size][size];
        stickyPheromone = new double[size][size]; 
        
        for(int i = 0; i < size; i++) {
            for(int j = 0; j < size; j++) {
                pheromone[i][j] = 1.0;
                // 粘性费洛蒙初始为 1.0。只有存在数据依赖的边，这个值才会在更新时变动。
                stickyPheromone[i][j] = 1.0; 
            }
        }

        // 2. 预计算：混合刚性启发式信息 (Point 1: Heuristic)
        // 这一步是为了让蚂蚁"看见"哪些任务是 ProLiS_SRS 最难处理的(刚性大的)
        wf.calcPURank(proLisSRS.getTheta()); // 先计算概率 Rank
        double fastestSpeed = VM.SPEEDS[VM.FASTEST];
        rigidityHeuristic = new double[size];
        
        for(Task t : wf) {
            // 计算局部刚性压力 (Local Rigidity Pressure)
            // 分子：入边的最大刚性传输时间
            double maxInEdgeTime = 0;
            for(Edge e : t.getInEdges()) {
                double transTime = e.getDataSize() / (double)VM.NETWORK_SPEED;
                if(transTime > maxInEdgeTime) maxInEdgeTime = transTime;
            }
            
            // 分母：任务自身的最小弹性执行时间
            double elasticTime = t.getTaskSize() / fastestSpeed;
            
            // 刚性压力 = 传输 / (计算 + 极小值)
            // 值越大，说明该任务越依赖传输，越需要优先调度以寻找同机机会
            double rigidityPressure = maxInEdgeTime / (elasticTime + 0.0001);
            
            // 混合启发式 = (刚性压力 + 基础权重) * 全局概率Rank
            // 基础权重 0.5 保证纯计算任务也有基本的 Rank 权重
            rigidityHeuristic[t.getId()] = (rigidityPressure + 0.5) * t.getpURank();
        }

        // 3. 迭代主循环
        Benchmarks bench = new Benchmarks(wf);
        double maxMakespan = bench.getCheapSchedule().calcMakespan();
        Ant gbAnt = null; // 全局最优蚂蚁
        
        for(int iterIndex = 0; iterIndex < NO_OF_ITE; iterIndex++){
            
            // 动态松弛截止期 (Epsilon Deadline): 前期允许超时，后期收紧
            if(maxMakespan < wf.getDeadline() || iterIndex >= NO_OF_EPSILON_ITE)
                epsilonDeadline = wf.getDeadline();
            else
                epsilonDeadline = wf.getDeadline() +
                    (maxMakespan - wf.getDeadline()) * Math.pow((1-(double)iterIndex/NO_OF_EPSILON_ITE), 4);
            
            Ant lbAnt = null; // 本轮最优蚂蚁
            Ant[] ants = new Ant[NO_OF_ANTS];
            
            // --- 3.1 蚂蚁构建解 ---
            for(int antId = 0; antId < NO_OF_ANTS; antId++){
                ants[antId] = new Ant();
                ants[antId].constructASolution(); // 内部调用 ProLiS_SRS
                
                // 记录本轮最优 (Epsilon 比较逻辑)
                if(lbAnt == null || ants[antId].solution.isBetterThan(lbAnt.solution, epsilonDeadline))
                    lbAnt = ants[antId];
            }
            
            // --- 3.2 费洛蒙挥发 (Evaporation) ---
            for(int i = 0; i < size; i++) {
                for(int j = 0; j < size; j++) {
                    pheromone[i][j] *= EVAP_RATIO;
                    stickyPheromone[i][j] *= EVAP_RATIO; // 粘性也挥发
                }
            }
            
            // --- 3.3 费洛蒙更新 (Deposit) ---
            // 采用 MMAS 策略：只让最优蚂蚁释放
            Ant bestIterAnt = (gbAnt != null && random() > 0.9) ? gbAnt : lbAnt;
            bestIterAnt.releasePheromone(); // 释放标准和粘性费洛蒙
            
            // 限制费洛蒙范围 (防止停滞)
            limitPheromone(pheromone);
            limitPheromone(stickyPheromone);
            
            // 更新全局最优
            if(gbAnt == null || lbAnt.solution.isBetterThan(gbAnt.solution, epsilonDeadline)){
                gbAnt = lbAnt;
                // 打印日志监控收敛情况
                System.out.printf("Iteration：%3d\tCost: %5.2f\tTime: %5.2f\tDeadline: %5.2f\n",
                        iterIndex, gbAnt.getSolution().calcCost(), gbAnt.getSolution().calcMakespan(), epsilonDeadline);
            }
        }
        return gbAnt.getSolution();
    }
    
    private void limitPheromone(double[][] phero) {
        int size = phero.length;
        for(int i=0; i<size; i++){
            for(int j=0; j<size; j++){
                if(phero[i][j] > 1.0) phero[i][j] = 1.0;
                else if(phero[i][j] < 0.2) phero[i][j] = 0.2;
            }
        }
    }
    
    // =============================================================
    // 内部类：蚂蚁 (Ant)
    // =============================================================
    private class Ant {
        private Solution solution;
        private int[] taskIdList = new int[wf.size()]; // 记录蚂蚁走过的路径 (任务ID序列)
        
        public Solution constructASolution(){
            List<Task> L = new ArrayList<Task>(); 
            List<Task> S = new ArrayList<Task>(); // Ready Set (拓扑排序就绪集)
            S.add(wf.get(0));       

            // 重置拓扑计数器
            for(Task t : wf) t.setTopoCount(0);
            
            int tIndex = 0;
            // --- 步骤 A: 蚂蚁构建任务序列 ---
            while(S.size() > 0){
                Task task;       
                if(tIndex == 0) 
                    task = S.remove(0); // entry task
                else
                    // 核心：基于双层费洛蒙和刚性启发式选择下一个任务
                    task = chooseNextTask(taskIdList[tIndex-1], S); 
                
                taskIdList[tIndex] = task.getId();
                tIndex++;
                L.add(task);
                
                // 更新拓扑就绪集
                for(Edge e : task.getOutEdges()){
                    Task child = e.getDestination();
                    child.setTopoCount(child.getTopoCount() + 1);
                    if(child.getTopoCount() == child.getInEdges().size())
                        S.add(child);       
                }
            }

            // --- 步骤 B: 委托 ProLiS_SRS 构建解 ---
            // 这里直接调用你的 ProLiS_SRS.buildViaTaskList
            // 注意：因为 ProLiS_SRS 的 buildViaTaskList 是 package-private 的，
            // 且都在同一个包下，所以可以直接调用。
            solution = proLisSRS.buildViaTaskList(wf, L, epsilonDeadline);
            return solution;
        }
        
        // 核心选择逻辑：结合次序、启发式和粘性
        private Task chooseNextTask(int curTaskId, List<Task> S) {
            double sum = 0;
            double[] probs = new double[S.size()];
            
            for (int k = 0; k < S.size(); k++) {
                Task nextTask = S.get(k);
                int nextId = nextTask.getId();
                
                // 1. 标准费洛蒙 (Ordering Preference)
                double tau = pow(pheromone[curTaskId][nextId], ALPHA);
                
                // 2. 混合刚性启发式 (Rigidity + Rank)
                double eta = pow(rigidityHeuristic[nextId], BETA);
                
                // 3. 粘性费洛蒙 (Sticky Pheromone - 核心创新)
                // 逻辑：如果 curTask -> nextTask 有直接数据依赖，我们查看粘性值
                // 如果粘性值高，说明历史上它们在同一个VM上表现很好
                double rhoVal = 1.0; // 默认无粘性
                boolean hasDependency = false;
                
                // 检查是否有直接边相连
                for (Edge e : nextTask.getInEdges()) {
                    if (e.getSource().getId() == curTaskId) {
                        hasDependency = true;
                        break;
                    }
                }
                
                if (hasDependency) {
                    rhoVal = stickyPheromone[curTaskId][nextId];
                }
                double rho = pow(rhoVal, GAMMA); // GAMMA 通常 > ALPHA，表示强烈的结合意愿
                
                probs[k] = tau * eta * rho;
                sum += probs[k];
            }
            
            // 轮盘赌选择
            double slice = sum * random();
            double acc = 0;         
            for (int k = 0; k < S.size(); k++) {
                acc += probs[k];
                if (acc >= slice) {
                    return S.remove(k);
                }
            }
            return S.remove(S.size() - 1); // 兜底
        }
        
        // 费洛蒙释放逻辑
        public void releasePheromone() {
            // 1. 更新标准费洛蒙 (基于全局 Cost)
            // 奖励表现好的路径次序
            double globalReward = 1.0 / solution.calcCost() + 0.5;
            for(int i = 0; i < taskIdList.length - 1; i++) {
                pheromone[taskIdList[i]][taskIdList[i+1]] += globalReward;
            }
            
            // 2. 更新粘性费洛蒙 (基于局部同机部署 - Co-location)
            // 这是为了配合 ProLiS_SRS 的 "Slack Removal"：
            // 如果两个任务成功同机，刚性传输时间就消失了，ProLiS_SRS 就不会扣除那个时间，
            // 从而使得子截止期更宽裕，更容易选到便宜VM。这是一个正反馈循环。
            
            HashMap<Task, Allocation> mapping = solution.getRevMapping();
            
            for(Task parent : wf) {
                for(Edge edge : parent.getOutEdges()) {
                    Task child = edge.getDestination();
                    int u = parent.getId();
                    int v = child.getId();
                    
                    Allocation allocU = mapping.get(parent);
                    Allocation allocV = mapping.get(child);
                    
                    if(allocU != null && allocV != null) {
                        // 检查是否被 ProLiS_SRS 分配到了同一个 VM
                        if (allocU.getVM() == allocV.getVM()) {
                            // 成功粘合！给予重奖
                            // 奖励大小与节省下来的刚性传输时间成正比
                            double rigidTimeSaved = edge.getDataSize() / (double)VM.NETWORK_SPEED;
                            
                            // 归一化系数 (避免奖励数值过大导致矩阵失衡)
                            // 这里用 "最快计算时间" 做基准进行归一化
                            double normFactor = wf.get(0).getTaskSize() / VM.SPEEDS[VM.FASTEST] + 1.0;
                            double stickyReward = (rigidTimeSaved / normFactor) + 0.5;
                            
                            stickyPheromone[u][v] += stickyReward;
                        }
                    }
                }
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