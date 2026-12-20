import type { Agent } from './data';

export function Goal({ goal, compact = false }: { goal: NonNullable<Agent['goal']>; compact?: boolean }) {
  const done = goal.current === goal.steps.length;
  return <details className="personal-goal" open={!compact}>
    <summary>
      <strong>{goal.objective}</strong>
      <span>{done ? 'Complete' : (goal.current + 1) + '/' + goal.steps.length + ' · ' + goal.steps[goal.current]}</span>
    </summary>
    <p>{goal.progress}</p>
    {goal.waiting && <p className="obstacle">{goal.waiting}</p>}
    <ol>{goal.steps.map((step, i) =>
      <li key={step} aria-current={i === goal.current ? 'step' : undefined}>
        {i < goal.current && <span aria-label="Done">✓ </span>}{step}
      </li>)}</ol>
  </details>;
}
