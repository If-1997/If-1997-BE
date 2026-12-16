package com.if1997.contract.engine;

import com.if1997.contract.model.Scenario;

public interface ScenarioProvider {
	double marketGrowth(Scenario scenario, int year);
}
