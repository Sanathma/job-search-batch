import { Component, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';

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

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.html',
  styleUrl: './app.scss'
})
export class App {
  private readonly http = inject(HttpClient);

  readonly jobs = signal<JobListing[]>([]);
  readonly search = signal('');
  readonly selectedJob = signal<JobListing | null>(null);
  readonly loading = signal(false);
  readonly running = signal(false);
  readonly error = signal('');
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
      return [job.title, summary.employer, summary.location, summary.compensation]
        .some(value => (value || '').toLowerCase().includes(term));
    });

    return [...list].sort((a, b) => {
      const priorityDifference = this.employerPriority(b) - this.employerPriority(a);
      if (priorityDifference !== 0) return priorityDifference;
      return b.id - a.id;
    });
  });

  readonly employers = computed(() => new Set(
    this.jobs().map(job => this.getSummary(job).employer).filter(Boolean)
  ).size);

  constructor() {
    this.loadJobs();
  }

  loadJobs(): void {
    this.loading.set(true);
    this.error.set('');
    this.http.get<JobListing[]>('/api/v1/jobs').subscribe({
      next: jobs => {
        this.jobs.set(jobs);
        this.lastUpdated.set(new Date());
        this.loading.set(false);
      },
      error: () => {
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
    this.error.set('');
    this.http.post('/api/v1/jobs/run', {
      searchQuery,
      maxResults: this.maxResults()
    }).subscribe({
      next: () => {
        window.setTimeout(() => {
          this.loadJobs();
          this.running.set(false);
        }, 1200);
      },
      error: () => {
        this.error.set('The job search could not be started.');
        this.running.set(false);
      }
    });
  }

  employerPriority(job: JobListing): number {
    const employer = (this.getSummary(job).employer || '').toLowerCase();
    const index = this.popularEmployers.findIndex(name => employer.includes(name));
    return index >= 0 ? this.popularEmployers.length - index : 0;
  }

  isPopularEmployer(job: JobListing): boolean {
    return this.employerPriority(job) > 0;
  }

  getSummary(job: JobListing): JobSummary {
    return typeof job.summary === 'object' && job.summary ? job.summary : {};
  }

  selectJob(job: JobListing): void {
    this.selectedJob.set(job);
  }

  closeDetails(): void {
    this.selectedJob.set(null);
  }

  openListing(job: JobListing): void {
    window.open(job.sourceUrl, '_blank', 'noopener,noreferrer');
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
