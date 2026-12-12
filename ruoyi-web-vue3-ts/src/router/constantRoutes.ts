import type { RouteRecordRaw } from 'vue-router'

// 使用异步导入替代直接导入，避免循环依赖问题
// import PatientHome from "../view/Patient/PatientHome.vue"
// import Register from '../view/Register.vue'
// import DoctorHome from '../view/Doctor/DoctorHome.vue'
// import Login from '../view/Login.vue'
// import ForgotPassword from '../view/ForgotPassword.vue'

// 路由配置
const constantRoutes: Array<RouteRecordRaw> = [
    {
        path: '/login',
        name: 'login', 
        component: () => import('../view/Login.vue')
    },
    {
        path: '/register',
        name: 'register',
        component: () => import('../view/Register.vue')
    },
    {
        path: '/forgot-password',
        name: 'forgotPassword',
        component: () => import('../view/ForgotPassword.vue')
    },
    {
        path: '/patient',
        name: 'patientHome',
        component: () => import("../view/Patient/PatientHome.vue"),
        redirect: '/patient/personalInformation',
        children: [
            {
                path: 'personalInformation',
                name: 'patientPersonalInfo',
                component: () => import("../view/Patient/PersonalInformation.vue")
            },
            // {
            //     path: 'registeredmanagement', 
            //     name: 'patientRegistration',
            //     component: () => import("../view/Patient/Registeredmanagement.vue")
            // },
            {
                path: 'reserveinfo',
                name: 'patientReservation', 
                component: () => import("../view/Patient/Reserveinformation.vue")
            },
            {
                path: 'myMedical',
                name: 'myMedical',
                component: () => import("../view/Patient/MyMedical.vue")
            }
            // 病历授权已并入 MyMedical.vue 的「授权管理」弹窗，
            // 旧的假数据 Permission.vue 及其路由一并删除（T6 判据 5）。
        ]
    },
    {
        path: '/doctor',
        name: 'doctorHome',
        component: () => import("../view/Doctor/DoctorHome.vue"),
        redirect: '/doctor/index',
        children: [
            {
                path: 'index',
                name: 'doctorIndex',
                component: () => import("../view/Doctor/index.vue")
            },
            {
                path: 'info',
                name: 'doctorInfo',
                component: () => import("../view/Doctor/DoctorInfo.vue")
            },
            // {
            //     path: 'patientManagement',
            //     name: 'patientManagement', 
            //     component: () => import("../view/Doctor/PatientManagement.vue")
            // },
            {
                path: 'appointmentManagement',
                name: 'appointmentManagement',
                component: () => import("../view/Doctor/appointmentManagement.vue")
            },
            {
                path: 'records',
                name: 'medicalRecords',
                component: () => import("../view/Doctor/MedicalRecords.vue") 
            }
        ]
    },
    {
        // 管理台骨架（T4）：路由与导航先落地，业务页由 T5/T7/T8/T9 填充。
        // 未实现的入口指向明确的「待实施」说明页，不放任何示例数据。
        path: '/admin',
        name: 'adminHome',
        component: () => import("../view/Admin/AdminHome.vue"),
        redirect: '/admin/index',
        meta: { roles: ['admin'] },
        children: [
            {
                path: 'index',
                name: 'adminIndex',
                component: () => import("../view/Admin/AdminIndex.vue"),
                meta: { roles: ['admin'], title: '概览' }
            },
            {
                path: 'users',
                name: 'adminUserRole',
                component: () => import("../view/Admin/UserRoleManagement.vue"),
                meta: { roles: ['admin'], title: '用户角色' }
            },
            {
                path: 'hospital',
                name: 'adminHospitalDict',
                component: () => import("../view/Admin/HospitalDict.vue"),
                meta: { roles: ['admin'], title: '机构字典', pending: true }
            },
            {
                path: 'record-meta',
                name: 'adminRecordMetadata',
                component: () => import("../view/Admin/RecordMetadata.vue"),
                meta: { roles: ['admin'], title: '病历元数据', pending: true }
            },
            {
                path: 'audit',
                name: 'adminAuditLog',
                component: () => import("../view/Admin/AuditLog.vue"),
                meta: { roles: ['admin'], title: '审计日志', pending: true }
            },
            {
                path: 'summary',
                name: 'adminOperationSummary',
                component: () => import("../view/Admin/OperationSummary.vue"),
                meta: { roles: ['admin'], title: '运营汇总', pending: true }
            }
        ]
    },
    {
        path: '/',
        redirect: '/login'
    }
];

export default constantRoutes;
