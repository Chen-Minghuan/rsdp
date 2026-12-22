import StatusPill from '@/components/StatusPill.vue'
import { NButton, NProgress, type DataTableColumns } from 'naive-ui'
import { h } from 'vue'
import { useRouter } from 'vue-router'
import type { TaskItem } from '@/types/task'

export function useImportTaskColumns() {
  const router = useRouter()
  function statusText(status: TaskItem['status']) {
    switch (status) {
      case 'pending':
        return '等待中'
      case 'processing':
        return '识别中'
      case 'done':
        return '已完成'
      case 'partial_success':
        return '部分成功'
      case 'failed':
        return '失败'
      default:
        return '未知'
    }
  }

  function goToProduct(rspuId: string) {
    router.push(`/products/${rspuId}`)
  }

  /** 识别任务紧凑表格列：固定高度内滚动，任务多时不再撑长页面 */
  const taskColumns: DataTableColumns<TaskItem> = [
    {
      title: '状态',
      key: 'status',
      width: 96,
      render: (row) => h(StatusPill, { value: row.status, label: statusText(row.status) })
    },
    {
      title: '文件',
      key: 'fileName',
      ellipsis: { tooltip: true }
    },
    {
      title: '进度',
      key: 'progress',
      width: 180,
      render: (row) => h(NProgress, {
        percentage: row.progress,
        processing: row.status === 'pending' || row.status === 'processing',
        status: row.status === 'failed' ? 'error' : 'default'
      })
    },
    {
      title: '异常',
      key: 'errorMessage',
      width: 200,
      ellipsis: { tooltip: true },
      render: (row) => {
        if (row.errorMessage) return h('span', { style: 'color: #d03050;' }, row.errorMessage)
        if (row.pollError) return h('span', { style: 'color: #f0a020;' }, `进度查询异常：${row.pollError}`)
        return '-'
      }
    },
    {
      title: '操作',
      key: 'actions',
      width: 90,
      render: (row) => row.rspuId
        ? h(NButton, { size: 'small', onClick: () => goToProduct(row.rspuId) }, { default: () => '查看产品' })
        : null
    }
  ]

  return {
    taskColumns
  }
}
