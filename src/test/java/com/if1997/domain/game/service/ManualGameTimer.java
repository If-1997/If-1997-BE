package com.if1997.domain.game.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.if1997.domain.game.timer.GameTimer;

/**
 * 시간을 직접 돌리는 가짜 타이머. advance로 시계를 움직이면 그 사이에 기한이 된 작업을 시각 순서대로 실행한다.
 * 작업을 실행하는 동안에는 이 객체의 락을 잡지 않으므로, 작업 안에서 다시 예약해도 되고 여러 스레드에서 써도 된다.
 */
class ManualGameTimer implements GameTimer {

	final class Task implements Scheduled {

		private final Instant at;
		private final long order;
		private final Runnable action;

		private Task(Instant at, long order, Runnable action) {
			this.at = at;
			this.order = order;
			this.action = action;
		}

		Instant at() {
			return at;
		}

		/** 예약 목록에서 빼지 않고 바로 실행한다. 동시성 테스트에서 타이머가 울리는 것을 흉내 낼 때 쓴다. */
		void run() {
			action.run();
		}

		@Override
		public void cancel() {
			synchronized (ManualGameTimer.this) {
				tasks.remove(this);
			}
		}
	}

	private final MutableClock clock;
	private final List<Task> tasks = new ArrayList<>();
	private long nextOrder;

	ManualGameTimer(MutableClock clock) {
		this.clock = clock;
	}

	@Override
	public synchronized Scheduled schedule(Instant at, Runnable action) {
		Task task = new Task(at, nextOrder++, action);
		tasks.add(task);
		return task;
	}

	/** 시계를 duration만큼 돌리며, 기한이 된 작업을 시각 순(같으면 예약 순)으로 실행한다. */
	void advance(Duration duration) {
		Instant target = clock.instant().plus(duration);
		while (true) {
			Optional<Task> next = takeNextDueBy(target);
			if (next.isEmpty()) {
				break;
			}
			Task task = next.get();
			if (task.at().isAfter(clock.instant())) {
				clock.set(task.at());
			}
			task.run();
		}
		clock.set(target);
	}

	/** 가장 먼저 울릴 작업을 목록에서 꺼낸다. 실행은 하지 않는다. */
	synchronized Task takeNext() {
		Task task = tasks.stream().min(order()).orElseThrow();
		tasks.remove(task);
		return task;
	}

	synchronized List<Task> pending() {
		return List.copyOf(tasks);
	}

	private synchronized Optional<Task> takeNextDueBy(Instant target) {
		Optional<Task> next = tasks.stream()
				.filter(task -> !task.at().isAfter(target))
				.min(order());
		next.ifPresent(tasks::remove);
		return next;
	}

	private static Comparator<Task> order() {
		return Comparator.comparing(Task::at).thenComparingLong(task -> task.order);
	}
}
