import { Component, computed, DestroyRef, effect, ElementRef, HostListener, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { exhaustMap, Subject, takeUntil, takeWhile, timer } from 'rxjs';

interface JobSummary {
  role?: string;
  employer?: string;
  location?: string;
  compensation?: string;
  responsibilities?: string[] | string;
  requirements?: string[] | string;
  benefits?: string[] | string;
  verification?: string;
  sourceUrl?: string;
}

interface JobListing {
  id: number;
  searchDate: string;
  title: string;
  sourceUrl: string;
  summary: JobSummary | string;
  createdAt: string;
}

interface JobRunResponse {
  executionId: number;
}

interface JobRunStatus {
  executionId: number;
  status: string;
  message: string | null;
  listings: JobListing[];
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.html',
  styleUrl: './app.scss'
})
export class App {
  private readonly http = inject(HttpClient);
  private readonly destroyRef = inject(DestroyRef);
  private readonly searchStarted = new Subject<void>();

  readonly jobs = signal<JobListing[]>([]);
  readonly search = signal('');
  readonly selectedJob = signal<JobListing | null>(null);
  readonly loading = signal(false);
  readonly running = signal(false);
  readonly error = signal('');
  readonly connected = signal(true);
  readonly lastUpdated = signal(new Date());
  readonly searchOption = signal('Lead Software Engineer');
  readonly customSearch = signal('');
  readonly maxResults = signal(20);

  private readonly popularEmployers = [
    'jpmorgan', 'jp morgan', 'wells fargo', 'citi', 'citigroup',
    'capital one', 'bank of america', 'amazon', 'aws', 'microsoft',
    'google', 'ibm', 'at&t', 'state farm', 'charles schwab', 'dell', 'gm financial'
  ];

  readonly filteredJobs = computed(() => {
    const term = this.search().trim().toLowerCase();
    const list = !term ? this.jobs() : this.jobs().filter(job => {
      const summary = this.getSummary(job);
      return [job.title, this.employerName(job), summary.location, summary.compensation]
        .some(value => (value || '').toLowerCase().includes(term));
    });

    return [...list].sort((a, b) => {
      const priorityDifference = this.employerPriority(b) - this.employerPriority(a);
      if (priorityDifference !== 0) return priorityDifference;
      return b.id - a.id;
    });
  });

  readonly employers = computed(() => new Set(
    this.jobs().map(job => this.employerName(job)).filter(Boolean)
  ).size);

  readonly withPay = computed(() => this.jobs().filter(job => this.compensation(job)).length);

  private readonly closeButton = viewChild<ElementRef<HTMLButtonElement>>('closeButton');
  private openedFrom: HTMLElement | null = null;

  constructor() {
    effect(() => this.closeButton()?.nativeElement.focus());
    this.loadJobs();
  }

  loadJobs(): void {
    this.loading.set(true);
    this.error.set('');
    this.http.get<JobListing[]>('/api/v1/jobs').pipe(
      takeUntil(this.searchStarted),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: jobs => {
        this.connected.set(true);
        if (!this.running()) {
          this.jobs.set(jobs);
          this.lastUpdated.set(new Date());
        }
        this.loading.set(false);
      },
      error: () => {
        this.connected.set(false);
        this.error.set('Could not reach the job search API.');
        this.loading.set(false);
      }
    });
  }

  runSearch(): void {
    const searchQuery = this.customSearch().trim() || this.searchOption();

    if (!searchQuery) {
      this.error.set('Enter a custom search term.');
      return;
    }

    this.running.set(true);
    this.searchStarted.next();
    this.loading.set(false);
    this.error.set('');
    this.http.post<JobRunResponse>('/api/v1/jobs/run', {
      searchQuery,
      maxResults: this.maxResults()
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: run => {
        this.connected.set(true);
        this.selectedJob.set(null);
        this.watchRun(run.executionId);
      },
      error: () => {
        this.error.set('The job search could not be started.');
        this.running.set(false);
      }
    });
  }

  private watchRun(executionId: number): void {
    const finished = ['COMPLETED', 'FAILED', 'STOPPED', 'ABANDONED', 'UNKNOWN'];
    timer(0, 2000).pipe(
      exhaustMap(() => this.http.get<JobRunStatus>(`/api/v1/jobs/runs/${executionId}`)),
      takeWhile(run => !finished.includes(run.status), true),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: run => {
        // Keep the previous results on screen until this run has something to show.
        if (run.listings.length > 0 || run.status === 'COMPLETED') {
          this.jobs.set(run.listings);
          this.lastUpdated.set(new Date());
        }
        if (finished.includes(run.status)) {
          this.running.set(false);
          if (run.status !== 'COMPLETED') {
            const shown = run.listings.length > 0 ? ' Partial results are shown.'
              : this.jobs().length > 0 ? ' Your previous results are shown.' : '';
            this.error.set((run.message || 'The search did not complete.') + shown);
          }
        }
      },
      error: () => {
        this.running.set(false);
        this.error.set('Could not retrieve search progress. Partial results are shown.');
      }
    });
  }

  employerPriority(job: JobListing): number {
    const employer = this.employerName(job).toLowerCase();
    const index = this.popularEmployers.findIndex(name =>
      // Match "Citi" as a whole word so that "Citizens" does not count.
      name === 'citi' ? /\bciti\b/.test(employer) : employer.includes(name));
    return index >= 0 ? this.popularEmployers.length - index : 0;
  }

  isPopularEmployer(job: JobListing): boolean {
    return this.employerPriority(job) > 0;
  }

  trackJob(_index: number, job: JobListing): number {
    return job.id;
  }

  getSummary(job: JobListing): JobSummary {
    return typeof job.summary === 'object' && job.summary ? job.summary : {};
  }

  /** Summaries sometimes run the location into the employer: "Acme | Location: Plano, TX". */
  employerName(job: JobListing): string {
    return (this.getSummary(job).employer || '').split(' | ')[0].trim();
  }

  /** Pay text, or '' when the summary holds a placeholder such as "Not stated" or "Salary". */
  compensation(job: JobListing): string {
    const pay = String(this.getSummary(job).compensation ?? '').trim();
    return /\d/.test(pay) ? pay : '';
  }

  /** Stable avatar color for each employer. */
  tone(job: JobListing): number {
    return [...(this.employerName(job) || job.title)]
      .reduce((sum, char) => sum + char.charCodeAt(0), 0) % 5;
  }

  selectJob(job: JobListing): void {
    this.openedFrom = document.activeElement as HTMLElement | null;
    this.selectedJob.set(job);
  }

  @HostListener('document:keydown.escape')
  closeDetails(): void {
    if (!this.selectedJob()) return;
    this.selectedJob.set(null);
    this.openedFrom?.focus();
  }

  private normalizeItems(value: unknown): string[] {
    if (Array.isArray(value)) return value.filter(item => typeof item === 'string');
    if (typeof value === 'string' && value.trim() && value !== 'Not stated') return [value];
    return [];
  }

  requirements(job: JobListing): string[] {
    return this.normalizeItems(this.getSummary(job).requirements);
  }

  responsibilities(job: JobListing): string[] {
    return this.normalizeItems(this.getSummary(job).responsibilities);
  }

  benefits(job: JobListing): string[] {
    return this.normalizeItems(this.getSummary(job).benefits);
  }
}
